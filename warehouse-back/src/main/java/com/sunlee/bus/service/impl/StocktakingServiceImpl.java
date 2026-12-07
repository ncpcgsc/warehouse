package com.sunlee.bus.service.impl;


import com.sunlee.bus.support.DeadlockRetry;
import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.entity.StocktakingWatermark;
import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.enums.StocktakingStatusEnum;
import com.sunlee.bus.mapper.StocktakingMapper;
import com.sunlee.bus.mapper.StocktakingWatermarkMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IStockFlowService;
import com.sunlee.bus.service.IStocktakingItemService;
import com.sunlee.bus.service.IStocktakingService;
import com.sunlee.sys.common.BizAssert;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.bus.support.GoodsBatchSupport;
import com.sunlee.bus.support.OperationLogSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 库存盘点服务实现（账实核对与盈亏调账）。
 *
 * <p><b>职责边界</b>：本实现只承担盘点单自身的业务编排，跨模块样板逻辑一律委托
 * {@code bus.support} 公共组件（同 {@code TransferServiceImpl}，不再逐段重复实现）：
 * <ul>
 *   <li>操作人解析 → {@link CurrentOperatorSupport}；</li>
 *   <li>全量商品精简快照查询 → {@link GoodsBatchSupport#listGoodsForSnapshot()}
 *       （只 select 盘点所需 5 字段，且<b>必须包含 0 库存商品</b>以发现盘盈）；</li>
 *   <li>操作日志落库 → {@link OperationLogSupport} + {@link BizModuleEnum#STOCKTAKING}；</li>
 *   <li>参数/状态校验 → {@link BizAssert}（统一抛
 *       {@link com.sunlee.sys.exception.BusinessException}，前端拿到可读文案）。</li>
 * </ul>
 *
 * <p><b>业务语义</b>：盘点是本系统<strong>唯一会真实调整全局库存</strong>的功能。
 * 建单时对全部商品（含 0 库存商品）快照账面数量 {@code booknumber} → 录入实盘数
 * {@code realnumber} → 提交 → 库管员审核按 {@code diff = real - book} 原子调账。
 *
 * <p><b>并发与事务约定</b>：类级 {@code @Transactional}；状态流转一律通过
 * {@code StocktakingMapper#claimSubmit}/{@code claimAudit}/{@code claimVoid} 原子抢占——
 * 尤其 {@code claimAudit} 必须原子，否则并发双审核会导致库存<strong>重复调账</strong>。
 *
 * @see StocktakingStatusEnum 状态取值与流转
 * @author sunlee
 */
@Service
@Transactional
public class StocktakingServiceImpl extends ServiceImpl<StocktakingMapper, Stocktaking> implements IStocktakingService {

    @Autowired
    private IStocktakingItemService stocktakingItemService;

    /** 审核调账时仍需要按商品直调库存（盘点之外的库存动作不归本服务管） */
    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private GoodsBatchSupport goodsBatchSupport;

    @Autowired
    private CurrentOperatorSupport currentOperatorSupport;

    @Autowired
    private OperationLogSupport operationLogSupport;

    /**
     * 库存变动流水账 —— 用于在审核时把"盘点期间发生的正常出入库"从盈亏差额中剔除。
     *
     * <p>v1.4.7 引入。在此之前本系统没有任何库存流水表，盘点无法区分
     * "实盘与账面的差异"究竟来自真实盈亏，还是来自建单之后、实盘之前发生的
     * 合法出入库，只能一律按盈亏调账。
     */
    @Autowired
    private IStockFlowService stockFlowService;

    /** v1.7.3：盘点单流水水位（期间变动窗口的精确边界，见 {@link StocktakingWatermark}） */
    @Autowired
    private StocktakingWatermarkMapper watermarkMapper;

    /**
     * v1.8.32 P3-5：原子守卫式实盘数 UPDATE 必须直连项目专用 Mapper（BaseMapper 没有
     * 该方法，且 ServiceImpl#getBaseMapper() 返回的也是 BaseMapper<T>，强转会丢方法）。
     */
    @Autowired
    private com.sunlee.bus.mapper.StocktakingItemMapper stocktakingItemMapper;

    @Override
    public void saveStocktaking(Stocktaking stocktaking) {
        BizAssert.notBlank(stocktaking.getTitle(), "请填写盘点名称");

        String stockuser = currentOperatorSupport.currentName("未知用户");
        stocktaking.setStatus(StocktakingStatusEnum.DRAFT.getCode());
        stocktaking.setStockuser(stockuser);

        // 快照当前全部在库商品的账面数量（含 0 库存商品：账面 0 实盘有货即盘盈）；
        // 由公共组件一次 IN 查询精简字段，避免全表字段扫描带来的 I/O 与对象创建开销
        // 2026-09-11: 建单时间必须晚于"账面快照完成时刻"。
        // stocktime 是「盘点期间净变动」窗口的左端，窗口内的变动会被认为"实盘数已包含、
        // 但账面快照未包含"，从而在审核时补偿回损益计算。若 stocktime 早于快照查询时刻，
        // 落在 (stocktime, 快照查询) 之间的变动就会被同时算进快照与期间变动 —— 重复扣减。
        // 因此顺序固定为：先查快照 → 再打时间戳 → 落库。
        //
        // v1.7.3 水位机制：秒级 DATETIME 无法区分同一秒内"快照前 / 快照后"的先后
        // （左开漏补偿、左闭重复补偿，实测各踩一次坑）。改为在快照查询<b>之前</b>打
        // 流水水位 MAX(id)——之后提交的流水 id 必然更大、必然不在快照里，
        // 审核时按 ID 区间聚合即精确无歧义（详见 loadPeriodDeltas）。
        long snapFlowId = stockFlowService.currentMaxFlowId();
        List<Goods> goodsList = goodsBatchSupport.listGoodsForSnapshot();
        BizAssert.notEmpty(goodsList, "当前无商品可盘点");

        stocktaking.setStocktime(new Date());
        this.save(stocktaking);

        List<StocktakingItem> items = goodsList.stream().map(g -> {
            StocktakingItem item = new StocktakingItem();
            item.setStocktakingid(stocktaking.getId());
            item.setGoodsid(g.getId());
            item.setProductcode(g.getProductcode());
            item.setGoodsname(g.getGoodsname());
            item.setSize(g.getSize());
            item.setBooknumber(g.getNumber() != null ? g.getNumber() : BigDecimal.ZERO);
            item.setRealnumber(null);
            return item;
        }).collect(Collectors.toList());
        stocktakingItemService.saveBatch(items);

        // 水位与盘点单同事务落库：建单失败一起回滚，不会留下孤儿水位行
        StocktakingWatermark wm = new StocktakingWatermark();
        wm.setStocktakingid(stocktaking.getId());
        wm.setSnapFlowId(snapFlowId);
        watermarkMapper.insert(wm);

        operationLogSupport.write(BizModuleEnum.STOCKTAKING, "发起盘点",
                "盘点单：" + stocktaking.getId() + "「" + stocktaking.getTitle()
                        + "」，快照商品 " + items.size() + " 项",
                stockuser);
    }

    @Override
    public IPage<Stocktaking> loadAllStocktaking(Integer page, Integer limit, Integer status) {
        QueryWrapper<Stocktaking> qw = new QueryWrapper<>();
        qw.eq(status != null, "status", status);
        qw.orderByDesc("stocktime");
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，由攻击者传 0/-1 即可拉爆；
        // 页号兜底为 1，每页上限 500（与 ReportController 对齐）
        int safePage = PaginationUtil.safePage(page);
        long safeLimit = PaginationUtil.safeLimit(limit, 10);
        return this.page(new Page<>(safePage, safeLimit), qw);
    }

    @Override
    public List<StocktakingItem> loadStocktakingItems(Integer stocktakingid) {
        return stocktakingItemService.list(
                new QueryWrapper<StocktakingItem>().eq("stocktakingid", stocktakingid));
    }

    @Override
    public void updateRealNumber(Integer id, Integer itemId, BigDecimal realNumber, String operator) {
        Stocktaking stocktaking = this.getById(id);
        BizAssert.notNull(stocktaking, "盘点单不存在");
        BizAssert.notNegative(realNumber, "实盘数量不合法");

        StocktakingItem item = stocktakingItemService.getById(itemId);
        BizAssert.isTrue(item != null && id.equals(item.getStocktakingid()), "明细不属于该盘点单");

        // v1.8.32 P3-5：原子 UPDATE 实盘数 —— 把 status=DRAFT 守卫与写入合并为一次 SQL
        // （参见 StocktakingItemMapper.xml#updateRealNumberIfDraft），杜绝 TOCTOU 竞态：
        // A 线程查 status=DRAFT 通过、挂起；B 线程 submit 提交（status=DRAFT→SUBMITTED）；
        // A 线程继续 updateById 即静默写入已提交单据。原代码正是这一形态——改为受影响行=0 判定失败。
        int rows = stocktakingItemMapper.updateRealNumberIfDraft(
                itemId, id, StocktakingStatusEnum.DRAFT.getCode(), realNumber);
        BizAssert.isTrue(rows > 0,
                "仅草稿状态的盘点单可录入实盘数（盘点单已提交或被并发抢占）");
    }

    @Override
    public int fillRealByBook(Integer id) {
        Stocktaking stocktaking = this.getById(id);
        BizAssert.notNull(stocktaking, "盘点单不存在");
        BizAssert.isTrue(StocktakingStatusEnum.DRAFT.matches(stocktaking.getStatus()),
                "仅草稿状态的盘点单可填充实盘数");
        // 只填未录入的行（realnumber IS NULL），用户已手工盘点的数据不被覆盖；
        // 填完后明细行仍可逐行修改例外值再提交
        return baseMapper.fillRealByBook(id);
    }

    @Override
    public void submitStocktaking(Integer id, String stockuser) {
        // 提交前校验：所有明细均已录入实盘数
        List<StocktakingItem> items = stocktakingItemService.list(
                new QueryWrapper<StocktakingItem>().eq("stocktakingid", id));
        BizAssert.notEmpty(items, "盘点单无明细");
        boolean hasUnCounted = items.stream().anyMatch(i -> i.getRealnumber() == null);
        BizAssert.isTrue(!hasUnCounted, "存在未录入实盘数量的明细，请先完成盘点录入");

        // 并发安全：原子抢占，仅当 status=0 时置为 1；受影响行数=0 表示已被其它线程处理
        // 2026-09-11: 第三个参数由 stocktime 改为 submittime —— 提交时刻是「实盘数冻结时刻」，
        // 作为盘点期间变动窗口的右端；建单时间 stocktime 保持不动（窗口左端）。
        int rows = baseMapper.claimSubmit(id, stockuser, new Date());
        BizAssert.isTrue(rows > 0, "该盘点单已提交或已处理，不能重复提交");

        // v1.7.3：回填提交水位 —— id 不大于它的流水都发生在实盘数确定之前，
        // 审核时与建单水位构成精确的期间变动窗口（历史单据无水位行则跳过，走时间窗回退）
        StocktakingWatermark wm = watermarkMapper.selectById(id);
        if (wm != null) {
            wm.setSubmitFlowId(stockFlowService.currentMaxFlowId());
            watermarkMapper.updateById(wm);
        }

        operationLogSupport.write(BizModuleEnum.STOCKTAKING, "提交盘点",
                "盘点单：" + id + "，明细 " + items.size() + " 项", stockuser);
    }

    /**
     * 审核盘点单并调账。
     *
     * <p><b>核心公式（v1.4.7 修正）</b>：
     * <pre>
     *   盈亏差额 = 实盘数 − (建单账面快照 + 盘点期间净变动)
     * </pre>
     *
     * <p><b>为什么必须补偿"期间净变动"</b>：盘点的实盘数是在某个时点清点得到的物理量，
     * 而账面上的 {@code booknumber} 是建单那一刻的快照。从建单到实盘冻结之间，
     * 系统仍可能发生正常入库/出库/退库 —— 这些量<b>已经包含在实盘数里</b>，
     * 却不在建单快照里。若直接算 {@code 实盘 − 快照}，这部分正常业务会被当成盘盈/盘亏
     * 再调一次账，结果是库存被凭空增减，且与调拨模块的口径互相矛盾。
     *
     * <p><b>期间净变动的取值口径</b>：
     * <ul>
     *   <li>窗口 = 流水 ID 区间 {@code (snapFlowId, submitFlowId]}（v1.7.3 水位机制）。
     *       原时间窗 {@code (stocktime, submittime]} 受秒级 DATETIME 限制，同一秒内
     *       无法区分先后——左开漏补偿（建单同秒出库 8 件全部丢失，实测）、
     *       左闭重复补偿（建单同秒入库 100 被多扣，同样实测），均不正确；
     *       流水主键自增与提交先后一致，以水位为边界即精确无歧义（详见 loadPeriodDeltas）；
     *       历史单据无水位时仍走时间窗回退，行为与升级前一致；</li>
     *   <li>数据源 = {@code bus_stock_flow} 库存流水账，按商品一次性聚合（非逐条查询，避免 N+1）；</li>
     *   <li>排除类型 = {@link StockChangeTypeEnum#STOCKTAKE}（盘点自身的调账），
     *       否则本单审核写入的流水会在重复审核/复盘时被当成业务变动，形成自我引用。</li>
     * </ul>
     *
     * <p><b>与调拨处理的对称性</b>：调拨的 {@code executeTransfer} 同样计算
     * {@code periodDelta = 实时余额 − 建单快照}，但调拨是零和移库、不改变公司总量，
     * 因此只需记录冲销日志、不影响移库数量；而盘点是<b>真实调账</b>，
     * 必须把期间变动从差额里算掉，否则账面会被改错。两者"检测期间变动"的思路一致，
     * 处置方式因业务性质不同而不同。
     *
     * @param id           盘点单ID
     * @param operateperson 审核人
     */
    @Override
    @DeadlockRetry
    public void auditStocktaking(Integer id, String operateperson) {
        // 并发安全：原子抢占，仅当 status=1 时置为 2，防止并发双审核导致库存重复调账
        int rows = baseMapper.claimAudit(id, operateperson, new Date());
        BizAssert.isTrue(rows > 0, "该盘点单已审核或状态已变更，不能重复审核");

        Stocktaking stocktaking = this.getById(id);
        BizAssert.notNull(stocktaking, "盘点单不存在");

        List<StocktakingItem> items = stocktakingItemService.list(
                new QueryWrapper<StocktakingItem>().eq("stocktakingid", id));
        BizAssert.notEmpty(items, "盘点单无明细");

        // 一次聚合查出全部商品的期间净变动（空结果表示期间无任何库存动作）
        Map<Integer, BigDecimal> periodDeltas = loadPeriodDeltas(stocktaking, items);

        // 逐行计算盈亏差额；任一明细异常即抛异常，整单随事务回滚
        int diffCount = 0;
        int periodAffectedCount = 0;
        // v1.8.52 / C-02：按 goodsId 升序处理明细再取库存锁。
        // 原顺序来自明细表自然序，与其它单据的商品顺序无关；盘点与出库/调拨若以
        // 相反顺序处理同一批商品就会交叉持锁。升序取锁让死锁环路在结构上不可能。
        // goodsid 为 null 的明细排在最先，使下面的 BizAssert 在任何 adjustStock 之前触发。
        items.sort(Comparator.comparing(StocktakingItem::getGoodsid,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        // v1.8.73 / P2-2：同一商品的多条明细先聚合净差额，再统一调账。
        // items 已按 goodsId 升序，LinkedHashMap 的迭代序即升序 —— 锁序契约不变；
        // 差额总和与逐条调用完全一致，只是把 N 次库存 UPDATE / 行锁获取
        // 降到 M 次（M=有盈亏的商品数）。明细自身的 diffnumber 仍逐条写回。
        Map<Integer, BigDecimal> diffByGoods = new LinkedHashMap<>();
        for (StocktakingItem item : items) {
            BizAssert.isTrue(item.getRealnumber() != null && item.getGoodsid() != null,
                    "存在未录入实盘数量的明细，无法审核");
            BigDecimal periodDelta = periodDeltas.getOrDefault(item.getGoodsid(), BigDecimal.ZERO);
            if (periodDelta.compareTo(BigDecimal.ZERO) != 0) {
                periodAffectedCount++;
            }
            BigDecimal diff = computeDiff(item, periodDelta);
            item.setDiffnumber(diff);
            if (diff.compareTo(BigDecimal.ZERO) != 0) {
                diffByGoods.merge(item.getGoodsid(), diff, BigDecimal::add);
                diffCount++;
            }
        }
        for (Map.Entry<Integer, BigDecimal> entry : diffByGoods.entrySet()) {
            // 同商品多条明细可能相互抵消；净额为零不产生任何库存动作
            if (entry.getValue().compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            // 变动类型标为 STOCKTAKE：该类型被排除在"期间净变动"聚合之外（见枚举注释）
            goodsService.adjustStock(entry.getKey(), entry.getValue(),
                    StockChangeTypeEnum.STOCKTAKE, "盘点单#" + id);
        }
        stocktakingItemService.updateBatchById(items);

        operationLogSupport.write(BizModuleEnum.STOCKTAKING, "审核调账",
                "盘点单：" + id + "，明细 " + items.size() + " 项，其中 "
                        + diffCount + " 项盈亏调账"
                        + (periodAffectedCount > 0
                            ? "；已冲销 " + periodAffectedCount + " 项盘点期间库存变动"
                            : ""),
                operateperson);
    }

    @Override
    public void voidStocktaking(Integer id, String operateperson) {
        // 并发安全：原子抢占，草稿/待审核 → 已作废；已审核(2)已调过账不允许作废
        int rows = baseMapper.claimVoid(id, operateperson, new Date());
        BizAssert.isTrue(rows > 0, "仅草稿或待审核状态的盘点单可作废");

        operationLogSupport.write(BizModuleEnum.STOCKTAKING, "作废",
                "作废盘点单：" + id + "（不调整库存）", operateperson);
    }

    @Override
    public void deleteStocktaking(Integer id) {
        Stocktaking stocktaking = this.getById(id);
        BizAssert.notNull(stocktaking, "盘点单不存在");
        BizAssert.isTrue(StocktakingStatusEnum.DRAFT.matches(stocktaking.getStatus()),
                "仅草稿状态的盘点单可删除");

        // v1.8.29：原子抢占删除（P2-1）。原实现 getById 校验草稿后直接 removeById，
        // 两步之间 claimSubmit 可能已把单据推进到「待审核」，与后续审核调账交错。
        // 改为一条带状态条件的 DELETE 抢占：返回 0 说明该单已被并发提交/删除。
        int claimed = baseMapper.claimDelete(id);
        BizAssert.isTrue(claimed > 0, "该盘点单已被处理，请勿重复操作");
        // 抢占成功后再删明细与水位行，避免主表没删成却留下孤儿数据
        stocktakingItemService.remove(new QueryWrapper<StocktakingItem>().eq("stocktakingid", id));
        watermarkMapper.deleteById(id);
        operationLogSupport.write(BizModuleEnum.STOCKTAKING, "删除",
                "删除盘点单：" + id, currentOperatorSupport.currentName("未知用户"));
    }

    // ===================== 内部工具 =====================

    /**
     * 批量加载各商品在「盘点期间」的库存净变动量。
     *
     * <p><b>v1.7.3 双路径</b>：
     * <ul>
     *   <li><b>主路径（水位）</b>：v1.7.3 起建单/提交都会打流水 ID 水位
     *       （{@code bus_stocktaking_watermark}）。流水主键自增、与提交先后一致，
     *       以 {@code (snapFlowId, submitFlowId]} 为窗口聚合即<b>精确无歧义</b>——
     *       id 大于快照水位的流水必然不在 booknumber 快照里（不会重复补偿），
     *       id 不大于提交水位的变动必然发生在实盘数确定之前（不会漏补偿）；</li>
     *   <li><b>回退路径（时间窗）</b>：历史单据无水位行，回退用
     *       {@code (stocktime, submittime]} 时间窗。左开右闭与升级前行为完全一致；
     *       秒级 DATETIME 的同秒歧义（同秒变动可能漏补偿或重复补偿）只影响这类
     *       旧单据，属于已知的历史局限，不再放大。</li>
     * </ul>
     *
     * <p><b>历史单据兼容</b>：v1.4.7 之前提交的单据没有 submittime（列是本次新增的），
     * 此时回退用 {@code stocktime} 作为右端。老单的 stocktime 恰是被
     * {@code claimSubmit} 覆盖后的提交时刻，语义正好吻合，因此窗口会退化为空区间
     * （左右端相同）→ 不补偿任何期间变动，行为与升级前完全一致，
     * <b>不会让历史单据在升级后重算出错</b>。
     *
     * @param stocktaking 盘点单主表（取其 id / stocktime / submittime）
     * @param items       盘点明细（取其商品ID集合）
     * @return 商品ID → 期间净变动；无变动的商品不出现在 Map 中，取值须用 getOrDefault
     */
    private Map<Integer, BigDecimal> loadPeriodDeltas(Stocktaking stocktaking, List<StocktakingItem> items) {
        Set<Integer> goodsIds = items.stream()
                .map(StocktakingItem::getGoodsid)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        // 主路径：水位区间（新单据）
        StocktakingWatermark wm = watermarkMapper.selectById(stocktaking.getId());
        if (wm != null && wm.getSnapFlowId() != null && wm.getSubmitFlowId() != null) {
            return stockFlowService.sumPeriodChangeByIdRange(
                    goodsIds, wm.getSnapFlowId(), wm.getSubmitFlowId());
        }

        // 回退路径：时间窗（历史单据 / 水位不完整）
        Date from = stocktaking.getStocktime();
        Date to = stocktaking.getSubmittime() != null
                ? stocktaking.getSubmittime()
                : stocktaking.getStocktime();
        if (from == null || to == null || !to.after(from)) {
            // 窗口无效（历史单据/时钟异常）→ 无期间变动，退化为原公式
            return Collections.emptyMap();
        }
        return stockFlowService.sumPeriodChange(goodsIds, from, to);
    }

    /**
     * 计算单行盈亏差额 {@code diff = 实盘 − (账面 + 期间净变动)}。
     *
     * <p>正数盘盈、负数盘亏。调用方需保证 {@code realnumber} 非 null（在审核循环中先断言）。
     *
     * <p>{@code periodDelta} 为盘点期间该商品的库存净变动（建单快照之后、实盘冻结之前
     * 由其它业务造成的增减）。把它加回账面基准，才能让"实盘数与账面数的差异"
     * 只反映真实盈亏，而不混入正常出入库。
     *
     * @param item        已录入实盘数的盘点明细
     * @param periodDelta 该商品的期间净变动，无变动传 0
     * @return 盈亏差额
     */
    private BigDecimal computeDiff(StocktakingItem item, BigDecimal periodDelta) {
        BigDecimal book = item.getBooknumber() != null ? item.getBooknumber() : BigDecimal.ZERO;
        BigDecimal real = item.getRealnumber() != null ? item.getRealnumber() : BigDecimal.ZERO;
        return real.subtract(book.add(periodDelta));
    }
}
