package com.sunlee.bus.service.impl;


import com.sunlee.bus.support.DeadlockRetry;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.OutboundMapper;
import com.sunlee.bus.mapper.OutboundReturnMapper;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.support.BizMonthUtils;
import com.sunlee.bus.support.BusNoGenerator;
import com.sunlee.bus.support.GoodsLockOrder;
import com.sunlee.bus.support.PriceResolver;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.bus.vo.OutboundBatchVo;
import com.sunlee.bus.vo.OutboundVo;
import com.sunlee.sys.common.PayTypeConst;
import com.sunlee.sys.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * <p><b>v1.8.0：已移除 FIFO 批次分批出库</b> —— 一次出库固定落 <b>一行</b>，
 * 不再按入库批次拆行，也不再写入 {@code batch_id} / {@code batch_no} /
 * {@code cost_price} / {@code group_no}（这四列保留为历史留档，不再由业务写入）。
 * 删单语义随之回到「一行一单」：按该行自身的数量净额回滚库存。
 *
 * @author sunlee
 * @since 2026-04-20
 */
@Service
@Transactional
public class OutboundServiceImpl extends ServiceImpl<OutboundMapper, Outbound> implements IOutboundService {

    @Autowired
    private IGoodsService goodsService;

    /** v1.8.60 / PRICE-01：默认单价唯一解析入口（加权平均入库价 → 档案价）。 */
    @Autowired
    private PriceResolver priceResolver;

    @Autowired
    private OutboundReturnMapper outboundReturnMapper;

    /** v1.7.3：校验领用部门（领用人）确实存在，避免出库单挂到不存在的部门造成汇总遗漏 */
    @Autowired
    private com.sunlee.bus.service.ICustomerService customerService;

    /** A-01 第二批：出库列表查询条件下沉；导出端点条件不同（无 deptid/次级排序），保持原样。 */
    @Override
    public IPage<Outbound> pageByCondition(long pageNo, long limit, OutboundVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：客户/商品/仓位等值 + salestime 闭区间 + salestime/id 双列倒序。 */
    static QueryWrapper<Outbound> buildCondition(OutboundVo vo) {
        QueryWrapper<Outbound> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getCustomerid() != null && vo.getCustomerid() != 0, "customerid", vo.getCustomerid());
            qw.eq(vo.getGoodsid() != null && vo.getGoodsid() != 0, "goodsid", vo.getGoodsid());
            qw.eq(vo.getDeptid() != null && vo.getDeptid() != 0, "deptid", vo.getDeptid());
            qw.ge(vo.getStartTime() != null, "salestime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "salestime", vo.getEndTime());
        }
        qw.orderByDesc("salestime", "id");
        return qw;
    }

    /**
     * 添加商品销售（原子扣减库存，库存不足时抛异常并整体回滚）
     * @param entity 商品销售实体类
     * @return
     */
    @Override
    @DeadlockRetry
    public boolean save(Outbound entity) {
        return saveWithType(entity, StockChangeTypeEnum.OUTBOUND);
    }

    /**
     * 添加出库记录，并指定库存流水的变动类型。
     *
     * <p>存在意义：出库有两条业务来源 —— 直接出库（{@link StockChangeTypeEnum#OUTBOUND}）
     * 与领料确认出库（{@link StockChangeTypeEnum#REQUISITION}）。两者最终都落到本服务的
     * {@code save}，若不做区分，库存流水账里"谁把货领走了"将无法分辨，
     * 盘点期间变动冲销时也就无法给出可读的追溯信息。
     *
     * @param entity     出库实体
     * @param changeType 写入库存流水的变动类型
     */
    @Override
    @DeadlockRetry
    public boolean saveWithType(Outbound entity, StockChangeTypeEnum changeType) {
        Integer goodsId = entity.getGoodsid();
        BigDecimal number = entity.getNumber();
        if (goodsId == null || number == null || number.signum() <= 0) {
            throw new BusinessException("销售商品或数量不合法");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("销售商品不存在");
        }
        // 出库价校验：DDL 中 saleprice 为 DEFAULT NULL（注释"默认取成本价"），
        // 因此 null 是合法值（下游会用商品价兜底），不强制非空；
        // 但负数售价会让销售金额与毛利统计反向失真，必须拦截。
        if (entity.getSaleprice() != null
                && entity.getSaleprice().compareTo(java.math.BigDecimal.ZERO) < 0) {
            throw new BusinessException("出库价不能为负数");
        }
        // customerid（领用部门）守卫：为空时出库单仍能落库，但部门领用汇总
        // （deptOutboundSummary 按 customerid 分组）会静默漏掉该单，导致部门成本
        // 核算口径失真。领料确认路径由 RequisitionServiceImpl 回填领用人 customerid，
        // 不会受此守卫影响；这里拦的是"直接出库不选部门"的裸单。
        if (entity.getCustomerid() == null) {
            throw new BusinessException("领用部门不能为空");
        }
        // v1.7.3：部门必须真实存在。不校验时，出库单可挂到不存在的 customerid，
        // 部门领用汇总（按 customerid 分组）会静默漏掉该单，部门成本核算失真。
        if (customerService.getById(entity.getCustomerid()) == null) {
            throw new BusinessException("领用部门不存在");
        }
        // v1.7.3：单据 ID 改业务编码（CK + yyyyMMddHHmmss + 秒内序号）。
        if (entity.getId() == null || entity.getId().isBlank()) {
            entity.setId(BusNoGenerator.next(BusNoGenerator.PREFIX_OUTBOUND, Clock.systemDefaultZone(),
                    key -> BusNoGenerator.parseSequence(baseMapper.maxIdByPrefix(key), key)));
        }
        // v1.8.33：所属月份 —— 显式值优先，为空则由出库时间推导。
        // 推导不出（时间也为 null）时明确拒绝：若兜底成"当前月"，该行会被归到另一个月份，
        // 进而在下一次"按月份导入"时被误清空。
        // 注：领料确认出库同样经本方法落库，因此领料单也具备月份口径。
        if (entity.getMonth() == null || entity.getMonth().isBlank()) {
            entity.setMonth(BizMonthUtils.derive(
                    entity.getSalestime() != null ? entity.getSalestime() : new Date()));
        }
        if (!BizMonthUtils.isValid(entity.getMonth())) {
            throw new BusinessException("所属月份格式不合法（应为 yyyyMM，如 202604）");
        }

        // 原子扣减库存（按数据库实时库存校验，杜绝超卖）；同一事务内记流水 + 同步结存。
        // deptid 为 null = 自动分配（中心仓优先 + 级联其它仓位，历史行为）；
        // 非 null = 严格从该发货仓位扣减，不足则报错，供部门成本核算使用。
        goodsService.adjustStock(goodsId, number.negate(), changeType, "出库单", entity.getDeptid());
        return super.save(entity);
    }

    /**
     * 更新商品销售（按差值原子调整库存）
     *
     * <p>v1.8.0 起不再有"整组重算"分支：一行即一单，直接按
     * {@code delta = 旧数量 − 新数量} 调账即可。
     */
    @Override
    @DeadlockRetry
    public boolean updateById(Outbound entity) {
        // v1.5.2: selectById 改为行级排他锁（SELECT ... FOR UPDATE），原因同
        // InportServiceImpl.updateById —— 并发改单各算各的差值导致库存两次调账，
        // 且「改单 vs 退库」的 newNumber < returned 校验存在交错窗口；
        // 退库（OutboundReturnServiceImpl.addOutboundReturn）本就锁同一行，天然串行化。
        Outbound old = baseMapper.selectByIdForUpdate(entity.getId());
        if (old == null) {
            throw new BusinessException("销售记录不存在");
        }
        Integer goodsId = entity.getGoodsid();
        BigDecimal newNumber = entity.getNumber();
        if (goodsId == null || newNumber == null) {
            throw new BusinessException("销售商品或数量不合法");
        }
        // 与 save 保持一致：数量必须为正数。原实现只判 null，允许改成 0 或负数——
        // 负数量会让 delta = oldNumber - newNumber 变正，反而给库存"加回"数量，
        // 与出库语义完全相反（库存凭空增加）。
        if (newNumber.signum() <= 0) {
            throw new BusinessException("出库数量必须大于 0");
        }
        // 同 save：出库价允许为 null（默认取商品价），但不允许负数
        if (entity.getSaleprice() != null
                && entity.getSaleprice().compareTo(java.math.BigDecimal.ZERO) < 0) {
            throw new BusinessException("出库价不能为负数");
        }
        // 禁止修改商品：库存调整仅基于数量差值，改商品会导致旧商品库存未回补、新商品未扣减
        if (!goodsId.equals(old.getGoodsid())) {
            throw new BusinessException("不允许修改出库单的商品，请删除后重新录入");
        }
        // v1.8.29：与「不允许修改商品」对齐——发货仓位同样不允许改。
        // 数量差调账严格沿用 old.getDeptid()（当初从哪个部门扣的就回哪里），
        // 而 super.updateById(entity) 会把单据 deptid 覆盖成调用方传的新值；
        // 二者一旦分叉，后续退库按 sales.getDeptid()（新值）回加，
        // 库存就被加回了"从未扣过"的部门 → 两个部门的结存同时错乱。
        // 由于 bus_goods 总数不变，恒等式①查不出来，属静默数据损坏。
        if (!java.util.Objects.equals(entity.getDeptid(), old.getDeptid())) {
            throw new BusinessException("不允许修改出库单的发货部门，请删除后重新录入");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("销售商品不存在");
        }

        // v1.5.1: 改单数量不得小于已退库数量——否则净出库(newNumber - returned)变负，
        // 「退库量大于出库量」的矛盾永久留账，后续删除该单时的净额回滚也随之失效。
        BigDecimal returned = outboundReturnMapper.sumReturnedBySalesId(entity.getId());
        if (newNumber.compareTo(returned) < 0) {
            throw new BusinessException("出库数量不能小于已退库数量（已退 "
                    + returned.stripTrailingZeros().toPlainString() + " 件）");
        }
        BigDecimal oldNumber = old.getNumber() != null ? old.getNumber() : BigDecimal.ZERO;
        // 库存变更 = 旧数量 - 新数量（正：少卖→加回；负：多卖→扣减并校验）
        BigDecimal delta = oldNumber.subtract(newNumber);
        // v1.8.6-fix: 改单必须沿用原发货仓位，避免数量变化时走自动分配导致部门分布漂移。
        // 原单 deptid 为 null（老数据/自动分配）时保持原行为；指定仓位时严格回该仓位。
        goodsService.adjustStock(goodsId, delta, StockChangeTypeEnum.OUTBOUND, "出库单改单", old.getDeptid());
        return super.updateById(entity);
    }

    /**
     * 删除销售记录（级联软删除退货记录并回滚库存）
     *
     * <p>v1.8.0 起恢复「一行一单」语义：按该行自身的数量回滚，
     * 不再按 {@code group_no} 整组处理（历史拆分行的每一行现在都是独立出库行）。
     */
    @Override
    @DeadlockRetry
    public void deleteSales(String id) {
        if (id == null) {
            throw new BusinessException("销售记录ID不能为空");
        }
        // v1.5.2: 起始读取改为行级排他锁——已退库数量的统计必须在与退库写入互斥的
        // 临界区内完成，否则并发退库在「统计已退数」与「原子软删」之间提交时，
        // 净额回滚会用陈旧 returned 多加库存。
        Outbound sales = baseMapper.selectByIdForUpdate(id);
        if (sales == null) {
            throw new BusinessException("销售记录不存在");
        }
        // 先统计已退库数量（必须在软删除退库记录之前，否则 sum 的 isdelete=0 过滤会把已退记录漏掉）
        Integer goodsId = sales.getGoodsid();
        BigDecimal number = sales.getNumber() != null ? sales.getNumber() : BigDecimal.ZERO;
        BigDecimal returned = (goodsId != null && number.signum() > 0)
                ? outboundReturnMapper.sumReturnedBySalesId(sales.getId()) : BigDecimal.ZERO;
        // 原子软删主表作「并发删除守卫」：受影响行数=0 说明该单已被并发删除，
        // 不再级联软删与回滚库存，避免两个并发删除把库存重复加回（虚增）。
        int deleted = baseMapper.deleteById(sales.getId());
        if (deleted == 0) {
            throw new BusinessException("该销售记录已被删除，请勿重复操作");
        }
        // 级联软删除该销售单关联的所有退货记录。
        QueryWrapper<OutboundReturn> salesbackWrapper = new QueryWrapper<>();
        salesbackWrapper.eq("salesid", sales.getId());
        outboundReturnMapper.delete(salesbackWrapper);
        // 回滚库存：仅加回「实际未退库」的部分，避免已退库(部门退回库房)数量被重复加回。
        // v1.8.31（C-01 修复）：必须沿用 sales.getDeptid()，与扣减时严格同源。
        // 4 参 adjustStock 走「中心仓优先+级联」，会让"原单 deptid=X 指定仓位扣减"的货被加回中心仓，
        // 部门 X 结存永久少记、中心仓多记。商品总数不变 ⇒ 恒等式① 查不出。
        // 原单 deptid=null（自动分配）时仍回中心仓，行为不变；指定 deptid 时严格回该仓位。
        if (goodsId != null && number.signum() > 0) {
            BigDecimal netNumber = number.subtract(returned);
            if (netNumber.signum() > 0) {
                goodsService.adjustStock(goodsId, netNumber, StockChangeTypeEnum.OUTBOUND,
                        "出库单删除", sales.getDeptid());
            }
        }
    }

    // ==================== v1.8.33 按月份导入（导入前清空该月份） ====================

    /**
     * 冲销分组键：<b>商品 + 发货仓位</b>。
     *
     * <p>{@code deptid == null} 表示"原单走自动分配（中心仓优先级联）"，
     * 必须与非 null 的指定仓位分组分开冲销 —— 混在一起会让后者被加回中心仓。
     * record 自动生成 {@code equals/hashCode}，可直接作 Map 键。
     */
    private record PurgeKey(Integer goodsId, Integer deptid) {
    }

    @Override
    @DeadlockRetry
    public int importReplaceByMonths(List<Outbound> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new BusinessException("本次导入没有可写入的数据，未清空任何历史数据");
        }
        // 清空范围与写入范围派生自同一份 rows（红线 37：成对清单单一数据源）
        Set<String> months = new LinkedHashSet<>();
        for (Outbound r : rows) {
            if (!BizMonthUtils.isValid(r.getMonth())) {
                throw new BusinessException("存在月份为空或非法的出库行，未清空任何历史数据");
            }
            months.add(r.getMonth());
        }
        // 闸门（红线 37 单一数据源）：防止月份列被误填成日期序列时，一次导入清空整库出库单据
        if (months.size() > BizMonthUtils.MAX_PURGE_MONTHS) {
            throw new BusinessException("单次导入涉及 " + months.size() + " 个月份，超过上限 "
                    + BizMonthUtils.MAX_PURGE_MONTHS + " 个，请拆分文件后分次导入（未清空任何历史数据）");
        }
        int purged = purgeByMonths(months);
        // v1.8.53 / C-02：写入循环按 goodsId 升序取锁（months 集合仍派生自原始 rows）。
        for (Outbound r : GoodsLockOrder.ascending(rows, Outbound::getGoodsid)) {
            // 自调用：本方法经代理进入已建立事务，此处加入同一事务，任一行失败整批回滚
            save(r);
        }
        return purged;
    }

    /**
     * 清空指定月份的全部出库单：软删 + 按净额冲销库存，并级联软删其退库单。
     *
     * <p><b>顺序</b>（与 {@link #deleteSales(String)} 严格一致）：
     * ① 统计已退库 → ② 级联软删退库单 → ③ 原子软删主表 → ④ 冲销库存。
     *
     * <p><b>冲销分组</b>：按 {@link PurgeKey}（商品 + deptid）聚合。
     * {@code deptid == null} 组走 4 参 {@code adjustStock}（中心仓优先级联），
     * 非 null 组走 5 参（严格回加该仓位）—— 与扣减时同源。
     *
     * @return 被软删的出库单行数
     */
    int purgeByMonths(Collection<String> months) {
        if (months == null || months.isEmpty()) {
            return 0;
        }
        List<Outbound> victims = baseMapper.selectActiveByMonths(months);
        if (victims.isEmpty()) {
            return 0;
        }
        List<String> ids = new ArrayList<>(victims.size());
        for (Outbound v : victims) {
            ids.add(v.getId());
        }

        // ① 分组统计已退库数量（必须在软删之前）
        Map<String, BigDecimal> returnedMap = new HashMap<>();
        for (Map<String, Object> row : outboundReturnMapper.sumReturnedBySalesIds(ids)) {
            returnedMap.put(SqlRowReader.string(row, "salesid"), SqlRowReader.decimal(row, "returned"));
        }
        // ② 按「商品 + 发货仓位」聚合净额：净出库 = 出库数量 − 已退库数量
        Map<PurgeKey, BigDecimal> netByKey = new LinkedHashMap<>();
        for (Outbound v : victims) {
            Integer goodsId = v.getGoodsid();
            BigDecimal number = v.getNumber() != null ? v.getNumber() : BigDecimal.ZERO;
            if (goodsId == null || number.signum() <= 0) {
                continue;
            }
            BigDecimal net = number.subtract(returnedMap.getOrDefault(v.getId(), BigDecimal.ZERO));
            if (net.signum() <= 0) {
                continue;
            }
            netByKey.merge(new PurgeKey(goodsId, v.getDeptid()), net, BigDecimal::add);
        }

        // ③ 级联软删退库单 → ④ 原子软删主表
        outboundReturnMapper.logicDeleteBySalesIds(ids);
        int deleted = baseMapper.logicDeleteByMonths(months);
        // 并发守卫：行数不一致说明期间有并发删除/新单插入，按旧快照冲销会多加库存 → 撤销回滚
        if (deleted != victims.size()) {
            throw new BusinessException("该月份数据在导入期间被其他操作修改，已自动撤销本次导入，请稍后重试");
        }
        // ⑤ 净额冲销（按「商品 + 发货仓位」聚合，每组一次 adjustStock）
        // v1.8.52 / C-02：按 (goodsId, deptid) 升序取锁。原顺序为明细首次出现顺序，
        // 跨单据相反顺序会导致交叉持锁。以 goodsId 为主键排序即可消除环路；
        // deptid 作次级键，保证同一商品的多个仓位之间也是确定序（含 null 在前）。
        List<Map.Entry<PurgeKey, BigDecimal>> netEntries = new ArrayList<>(netByKey.entrySet());
        netEntries.sort(Comparator
                .comparing((Map.Entry<PurgeKey, BigDecimal> e) -> e.getKey().goodsId(),
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(e -> e.getKey().deptid(),
                        Comparator.nullsFirst(Comparator.naturalOrder())));
        for (Map.Entry<PurgeKey, BigDecimal> e : netEntries) {
            Integer deptid = e.getKey().deptid();
            if (deptid == null) {
                // 原单走自动分配 → 回加也必须走自动分配（4 参），保持同源
                goodsService.adjustStock(e.getKey().goodsId(), e.getValue(),
                        StockChangeTypeEnum.OUTBOUND, "导入清空");
            } else {
                goodsService.adjustStock(e.getKey().goodsId(), e.getValue(),
                        StockChangeTypeEnum.OUTBOUND, "导入清空", deptid);
            }
        }
        return deleted;
    }

    /**
     * 批量出库（v1.8.10）：同一领用部门一次性出库多种商品。
     *
     * <p>实现口径与 v1.8.9 多商品入库一致：整单字段校验一次，明细在<b>本类事务</b>内
     * 逐行调用既有 {@link #save(Outbound)}——完整复用商品存在/数量&gt;0/出库价非负/
     * 领用部门存在校验 + CK 单号生成 + adjustStock 扣减（deptid 口径不变：
     * 空=自动分配级联，指定=严格扣该仓位不足报错）。任一行 BusinessException
     * 整批回滚（含已执行行的 adjustStock），报错带「第 N 行」定位。
     */
    @Override
    @DeadlockRetry
    public String saveMultiGoodsOutbound(OutboundBatchVo vo, String operator) {
        if (vo == null || vo.getCustomerid() == null) {
            throw new BusinessException("请选择领用部门");
        }
        // 领用部门存在性整单校验一次（行级由 save 内同口径校验兜底）
        if (customerService.getById(vo.getCustomerid()) == null) {
            throw new BusinessException("领用部门不存在");
        }
        List<OutboundBatchVo.Item> items = vo.getItems();
        if (items == null || items.isEmpty()) {
            throw new BusinessException("请至少录入一行商品明细");
        }
        if (items.size() > 100) {
            throw new BusinessException("单次批量出库明细不能超过 100 行");
        }
        Date salestime = vo.getSalestime() != null ? vo.getSalestime() : new Date();
        String paytype = org.apache.commons.lang3.StringUtils.isNotBlank(vo.getPaytype())
                ? vo.getPaytype() : PayTypeConst.DEFAULT;
        // v1.8.58：批量出库未填价时，按有效入库单加权均价整批预取兜底价（无入库单回落档案价）。
        // 不放进逐行 save，避免 N+1；显式传入的 saleprice 原样保留。
        Set<Integer> goodsIds = new LinkedHashSet<>();
        for (OutboundBatchVo.Item item : items) {
            if (item.getGoodsid() != null) {
                goodsIds.add(item.getGoodsid());
            }
        }
        Map<Integer, BigDecimal> defaultPrices = priceResolver.resolveMap(goodsIds);
        String batchNo = BusNoGenerator.nextBatch(BusNoGenerator.PREFIX_OUTBOUND_BATCH);
        // v1.8.53 / C-02：同一事务内必须按 goodsId 升序取锁，避免与并发单据交叉持锁死锁。
        java.util.List<Integer> lockOrder = GoodsLockOrder.ascendingIndices(items, OutboundBatchVo.Item::getGoodsid);
        int row = 0;
        try {
            for (int idx : lockOrder) {
                row = idx + 1;
                OutboundBatchVo.Item item = items.get(idx);
                Outbound outbound = new Outbound();
                outbound.setCustomerid(vo.getCustomerid());
                outbound.setDeptid(vo.getDeptid());
                outbound.setGoodsid(item.getGoodsid());
                outbound.setNumber(item.getNumber());
                BigDecimal salePrice = item.getSaleprice();
                if (salePrice == null) {
                    salePrice = defaultPrices.get(item.getGoodsid());
                }
                if (salePrice == null) {
                    // 不允许绕过前端直接提交空价，否则 bus_sales.saleprice=NULL 会让金额报表静默记 0。
                    throw new BusinessException("未找到加权平均入库价，请填写出库价");
                }
                outbound.setSaleprice(salePrice);
                outbound.setPaytype(paytype);
                outbound.setSalestime(salestime);
                outbound.setOperateperson(operator);
                outbound.setRemark(rowRemark(vo.getRemark(), item.getRemark()));
                outbound.setBatchno(batchNo);
                save(outbound);
            }
        } catch (BusinessException e) {
            throw new BusinessException("第 " + row + " 行：" + e.getMessage());
        }
        return batchNo;
    }

    /** 行级备注：行备注优先，否则用整单备注；列宽 varchar(255) 截断 */
    private String rowRemark(String batchRemark, String itemRemark) {
        String raw = org.apache.commons.lang3.StringUtils.isNotBlank(itemRemark)
                ? itemRemark : org.apache.commons.lang3.StringUtils.trimToEmpty(batchRemark);
        return raw.length() > 255 ? raw.substring(0, 255) : raw;
    }

}
