package com.sunlee.bus.service.impl;

import com.sunlee.bus.support.DeadlockRetry;
import java.math.BigDecimal;

import com.sunlee.sys.common.CollectUtils;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.BusStock;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.enums.PermCodeEnum;
import com.sunlee.bus.enums.TransferStatusEnum;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.mapper.TransferMapper;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.ITransferItemService;
import com.sunlee.bus.service.ITransferService;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.sys.common.BizAssert;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.bus.support.GoodsBatchSupport;
import com.sunlee.bus.support.OperationLogSupport;
import com.sunlee.bus.support.PrivilegeSupport;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 库存调拨服务实现（部门间备件<strong>真实移库</strong>，基于 {@code bus_stock} 部门结存）。
 *
 * <p><b>职责边界</b>：本实现只承担调拨单自身的业务编排；五类"跨模块样板逻辑"
 * 一律委托给 {@code bus.support} 中已有的公共组件，不再在本类内重复实现：
 * <ul>
 *   <li>操作人解析 → {@link CurrentOperatorSupport}（无 HTTP 上下文时安全兜底，不 NPE）；</li>
 *   <li>商品批量预查与明细回填 → {@link GoodsBatchSupport}（一次 IN 查询，消灭循环 N+1）；</li>
 *   <li>库管员/超管权限判定 → {@link PrivilegeSupport} + {@link PermCodeEnum#TRANSFER_EXECUTE}；</li>
 *   <li>操作日志落库 → {@link OperationLogSupport} + {@link BizModuleEnum#TRANSFER}
 *       （写失败降级为 warn，不阻断主业务事务）；</li>
 *   <li>参数/状态校验 → {@link BizAssert}（统一抛 {@link com.sunlee.sys.exception.BusinessException}，
 *       由 Controller 原样返回给前端，不会落到全局兜底变成"系统繁忙"）。</li>
 * </ul>
 *
 * <p><b>并发与事务约定</b>（与 {@code StocktakingServiceImpl}、{@code RequisitionServiceImpl} 一致）：
 * 类级 {@code @Transactional} 保证整单原子；会改变 {@code status} 的方法一律通过
 * {@code TransferMapper#claimExecute}/{@code claimReject} 的
 * {@code UPDATE ... WHERE id=? AND status=?} 原子抢占实现，用受影响行数判定"是否已被其他线程处理"，
 * 杜绝"先查后改"导致的并发重复审核。
 *
 * @see TransferStatusEnum 状态取值与流转
 * @author sunlee
 */
@Service
@Transactional
public class TransferServiceImpl extends ServiceImpl<TransferMapper, Transfer> implements ITransferService {

    /**
     * 数据作用域哨兵：无登录态 / 无归属部门时用于 <b>fail-closed</b>——该值必然匹配不到
     * 任何调出/调入部门，等价于"返回空列表"。
     *
     * <p>引入原因（v1.8.22 P1-1）：原实现在「无 customerid 参数且无登录态」时
     * {@code scope == null} → 不追加任何过滤 → 退化成"看全表"。与
     * {@code RequisitionServiceImpl} 使用 -1 的 fail-closed 口径保持一致。
     */
    private static final int NO_DEPT_SCOPE = -1;

    @Autowired
    private ITransferItemService transferItemService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private GoodsBatchSupport goodsBatchSupport;

    @Autowired
    private PrivilegeSupport privilegeSupport;

    @Autowired
    private CurrentOperatorSupport currentOperatorSupport;

    @Autowired
    private OperationLogSupport operationLogSupport;

    @Autowired
    private BusStockMapper busStockMapper;

    @Autowired
    private NameFillSupport nameFillSupport;

    @Override
    public void saveTransfer(Transfer transfer) {
        BizAssert.notNull(transfer.getFromcustomerid(), "请选择调出与调入部门");
        BizAssert.notNull(transfer.getTocustomerid(), "请选择调出与调入部门");
        // 常量前置防御：两者均非空时用 Objects.equals 比较，避免 Integer 拆箱 NPE
        BizAssert.notEqual(transfer.getFromcustomerid(), transfer.getTocustomerid(), "调出与调入部门不能相同");
        BizAssert.notEmpty(transfer.getItems(), "请至少添加一项调拨备件");
        // v1.8.32 P3-3：明细上限。攻击者传 1 万行单据可一次性把锁链拉满、上限 500（与批量入/出库对齐，
        // 调拨还要加 X 锁更不应放更多；超出即拒）。
        BizAssert.isTrue(transfer.getItems().size() <= 500,
                "单次调拨明细不能超过 500 行");
        // v1.8.5（QA 第三轮 F11）：部门存在性校验。原实现只断言非空，幽灵部门可建调拨单，
        // 执行时才报"调出部门[]的备件..."（名称空白），单据成为悬空凭证。中心仓 999999 是
        // 虚拟仓（bus_customer 无主数据行），必须放行。
        BizAssert.isTrue(isDepartmentAvailable(transfer.getFromcustomerid()), "调出部门不存在，请重新选择");
        BizAssert.isTrue(isDepartmentAvailable(transfer.getTocustomerid()), "调入部门不存在，请重新选择");

        String applyuser = currentOperatorSupport.currentName("未知用户");
        transfer.setApplyuser(applyuser);
        transfer.setApplytime(new Date());
        transfer.setStatus(TransferStatusEnum.PENDING.getCode());
        this.save(transfer);

        // 一次性批量预查商品，替代逐行 getById（消灭循环 N+1）
        Map<Integer, com.sunlee.bus.entity.Goods> goodsMap =
                goodsBatchSupport.mapByGoodsId(transfer.getItems(), TransferItem::getGoodsid);
        List<TransferItem> items = transfer.getItems();
        // 2026-09-06 性能：建单快照原先在循环内逐条 getBalance(商品, 调出部门)，
        // 一张 N 条明细的调拨单 = N 次 SELECT（同一部门同一事务内重复往返）。
        // 改为循环前一次性批量预查（listBalances），N 次往返降为 1 次。
        // 语义等价：预查发生在任何写操作之前，"当前部门结存余额"与逐条读取完全一致，
        // 且保留"该部门无结存行 → null"的语义（执行期据此跳过期间变动计算）。
        Map<Integer, BigDecimal> bookstockMap =
                preloadBalancesNullable(items, transfer.getFromcustomerid());
        for (TransferItem item : items) {
            BizAssert.notNull(item.getGoodsid(), "备件或数量不合法");
            BizAssert.positive(item.getNumber(), "备件或数量不合法");
            BizAssert.isTrue(goodsMap.containsKey(item.getGoodsid()), "备件不存在");
            item.setTransferid(transfer.getId());
            // 建单快照：记录调出部门「当前部门结存(bus_stock)」余额，供执行审核时识别
            // 「建单→执行期间」的库存变动并冲销记录（与盘点 booknumber 对称、可追溯）。
            // 调出部门尚无结存行时为 null，持久化即 NULL，执行期按 null 跳过差额计算。
            item.setBookstock(bookstockMap.get(item.getGoodsid()));
        }
        transferItemService.saveBatch(items);

        operationLogSupport.write(BizModuleEnum.TRANSFER, "发起调拨",
                "调拨单：" + transfer.getId() + "，"
                        + customerName(transfer.getFromcustomerid()) + " → " + customerName(transfer.getTocustomerid())
                        + "，明细 " + items.size() + " 条",
                applyuser);
    }

    @Override
    public IPage<Transfer> loadAllTransfer(Integer page, Integer limit, Integer customerid, Integer status) {
        QueryWrapper<Transfer> qw = new QueryWrapper<>();
        qw.eq(status != null, "status", status);
        // 数据权限：超管/持 transfer:execute 的角色看全部（customerid 为可选过滤，null=不过滤）；
        // 普通部门用户强制限定本部门相关的调出/调入单（判定统一走 resolveScope，见其 Javadoc）。
        final Integer scope = resolveScope(customerid);
        qw.and(scope != null, w -> w.eq("fromcustomerid", scope).or().eq("tocustomerid", scope));
        qw.orderByDesc("applytime");

        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆；
        // 页号兜底为 1，每页上限 500
        int safePage = PaginationUtil.safePage(page);
        long safeLimit = PaginationUtil.safeLimit(limit, 10);
        IPage<Transfer> result = this.page(new Page<>(safePage, safeLimit), qw);
        fillCustomerNames(result.getRecords());
        return result;
    }

    /**
     * 解析当前用户的数据范围（列表与明细<b>共用同一口径</b>，避免两处判定漂移）。
     *
     * <ul>
     *   <li>超管 / 持 {@link PermCodeEnum#TRANSFER_EXECUTE} 的角色：返回请求参数
     *       （{@code null} 表示看全部）；</li>
     *   <li>其余用户：<b>忽略请求参数</b>，强制取 {@code user.getCustomerid()}；</li>
     *   <li>无登录态或无归属部门：返回 {@link #NO_DEPT_SCOPE}（fail-closed，必然匹配不到任何单据）。</li>
     * </ul>
     *
     * <p>v1.8.22（P1-1 水平越权修复）：原实现把请求参数 customerid 的优先级置于登录用户
     * 部门之上——任意持有 transfer:view 的部门用户传 customerid=&lt;他部门ID&gt; 即可查看
     * 他部门全部调出/调入单，与方法注释宣称的"部门用户仅可见本部门"自相矛盾。
     * 现与 RequisitionServiceImpl#loadAllRequisition 口径对齐。
     *
     * <p>v1.8.68（P0-2）：本方法从 {@code loadAllTransfer} 内联逻辑抽出，供
     * {@link #loadTransferItems} 复用——明细读取原先完全没有范围校验，
     * 持 transfer:view 的任意用户可遍历自增单号读取他部门调拨明细。
     */
    private Integer resolveScope(Integer requestedCustomerid) {
        User user = WebUtils.currentUserOrNull();
        final boolean allScope = user != null
                && privilegeSupport.isSuperOrPermitted(user, PermCodeEnum.TRANSFER_EXECUTE);
        if (allScope) {
            // 特权角色：传 null 表示看全部，传具体部门表示按该部门过滤。
            return requestedCustomerid;
        }
        // 非特权：忽略请求参数，强制本部门；无登录态或无归属部门 → fail-closed 返回空。
        Integer ownDept = user != null ? user.getCustomerid() : null;
        return ownDept != null ? ownDept : NO_DEPT_SCOPE;
    }

    /**
     * 单据是否落在当前用户可见范围内。
     *
     * <p>明细读取<b>不接受</b>请求参数指定部门（传 {@code null}），因此特权角色恒可见，
     * 非特权角色只有「调出或调入部门 = 本部门」才可见。用 {@link Objects#equals} 比较，
     * 避免部门字段为 null 时拆箱 NPE。
     */
    private boolean isTransferInScope(Transfer transfer) {
        Integer scope = resolveScope(null);
        if (scope == null) {
            return true;
        }
        return Objects.equals(scope, transfer.getFromcustomerid())
                || Objects.equals(scope, transfer.getTocustomerid());
    }

    @Override
    public List<TransferItem> loadTransferItems(Integer transferid) {
        // v1.8.68 / P0-2（IDOR）：原实现只有 eq("transferid", transferid) + 回填商品信息，
        // 没有任何部门范围校验 —— 持 transfer:view 的任意登录用户可遍历自增的 transferid
        // 读取他部门调拨明细（商品、编码、规格、数量、bookstock 快照余额）。
        // 现先按单据头做范围校验；越权与单据不存在一律返回空集（不抛 403，
        // 避免用「有无数据」反推单据存在性）。
        if (transferid == null) {
            return Collections.emptyList();
        }
        Transfer transfer = this.getById(transferid);
        if (transfer == null || !isTransferInScope(transfer)) {
            return Collections.emptyList();
        }
        List<TransferItem> items = transferItemService.list(
                new QueryWrapper<TransferItem>().eq("transferid", transferid));
        if (items == null || items.isEmpty()) {
            return items;
        }
        // 批量回填商品名称/编码/规格（内部一次 IN 查询）
        goodsBatchSupport.fillGoodsInfo(items);
        return items;
    }

    @Override
    @DeadlockRetry
    public void executeTransfer(Integer id, String operateperson) {
        // 并发安全：原子抢占，仅当 status=0 时置为 1；受影响行数=0 表示该单已被其它线程处理
        int rows = baseMapper.claimExecute(id, operateperson, new Date());
        BizAssert.isTrue(rows > 0, "该调拨单已处理，不能重复审核");

        Transfer transfer = this.getById(id);
        BizAssert.notNull(transfer, "调拨单不存在");

        List<TransferItem> items = transferItemService.list(
                new QueryWrapper<TransferItem>().eq("transferid", id));
        BizAssert.notEmpty(items, "调拨单无明细");

        // v1.8.31（C-04 修复）：按 goodsid 升序排序 items，使同一商品在「先 moveOut(from) 后 moveIn(to)」
        // 的执行顺序确定。两个并发调拨（A→B 与 B→A）即使都涉及同一商品，并发触达 moveOut/moveIn
        // 时对 (goods_id) 的加锁顺序也一致 ⇒ 大幅降低交叉死锁概率。
        // v1.8.51 / CON-01：跨单死锁（如同一商品被对向调拨）不再由 GoodsServiceImpl#adjustStock
        // 内层重试兜底 —— 1213/1205 会回滚整笔事务，内层重试会造成「HTTP 成功但写入部分丢失」。
        // 现由本处整单事务随调用方一起回滚，异常上抛，用户重试整笔调拨；根治见 isRetryableSqlConflict。
        items = items.stream()
                .sorted(Comparator.comparing(TransferItem::getGoodsid, Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.toList());

        // 校验明细商品均存在（批量预查，避免逐行 N+1）
        Map<Integer, com.sunlee.bus.entity.Goods> goodsMap = goodsBatchSupport.mapByGoodsId(items, TransferItem::getGoodsid);
        for (TransferItem item : items) {
            BizAssert.isTrue(goodsMap.containsKey(item.getGoodsid()),
                    "备件不存在（明细商品ID=" + item.getGoodsid() + "）");
        }

        // ===== 真实库存调拨：基于「部门结存(bus_stock)」实时余额做零和移库 =====
        // 同事务内：先原子扣减调出方（带 number >= 数量 下限守卫），再原子增加调入方。
        // 任一行实时余额不足 → 抛业务异常 → 整单（含上面的 claimExecute 状态变更）随 @Transactional 回滚，
        // 调拨单回到「待审核」，可修正后重新审核。
        // 该实时校验天然修正「审核期间库存被其它业务占用」导致的超额调拨——不再依赖建单时的快照数量。
        // 注意：调拨是公司内部 custody 转移，不改变公司总量，故不改动 bus_goods.number。
        String fromName = customerName(transfer.getFromcustomerid());
        String toName = customerName(transfer.getTocustomerid());

        // 性能：一次性批量预取「执行前」的调出方余额（原实现在循环内逐件 getBalance，
        // N 条明细 = N 次 SELECT）。预取发生在任何 moveOut/moveIn 之前，读到的是
        // "执行前实时余额"，与循环内逐件读取语义完全等价。
        Map<Integer, BigDecimal> beforeBalanceMap = preloadFromBalances(items, transfer.getFromcustomerid());

        for (TransferItem item : items) {
            BizAssert.positive(item.getNumber(), "调拨数量不合法（明细商品ID=" + item.getGoodsid() + "）");
            BigDecimal qty = item.getNumber();
            String goodsName = goodsMap.get(item.getGoodsid()).getGoodsname();

            // ===== 期间变动冲销（对称盘点 booknumber 模式）=====
            // 建单快照 = item.getBookstock()；执行时实时余额 = bus_stock 当前值（moveOut 之前读取）。
            // periodDelta = 实时余额 − 建单快照：即「建单→执行期间」由其它出入库业务引起的净变动。
            // 仅写入操作日志用于审计追溯，不改变本调拨的移库数量（仍按调拨单 qty 零和移库）。
            // 说明：本调拨本身只移动 qty 件，periodDelta 不属于本单的库存动作，故只记录不调整，
            // 避免把正常业务变动误算进调拨，也避免与实时 moveOut 守卫（防超额）冲突。
            if (item.getBookstock() != null) {
                // 改用循环前预取的执行前余额（未持有该商品时为 0），避免逐件 SELECT
                BigDecimal realBal = beforeBalanceMap.get(item.getGoodsid());
                BigDecimal real = (realBal == null ? BigDecimal.ZERO : realBal);
                BigDecimal periodDelta = real.subtract(item.getBookstock());
                if (periodDelta.compareTo(BigDecimal.ZERO) != 0) {
                    operationLogSupport.write(BizModuleEnum.TRANSFER, "执行期间库存变动冲销",
                            "调拨单：" + id + " 备件[" + goodsName + "] 建单余额="
                                    + item.getBookstock().stripTrailingZeros().toPlainString()
                                    + " 执行时余额=" + real.stripTrailingZeros().toPlainString()
                                    + " 期间净变动=" + periodDelta.stripTrailingZeros().toPlainString()
                                    + "（该差额由其它出入库业务引起，不计入本调拨移库数量 "
                                    + qty.stripTrailingZeros().toPlainString() + " 件）",
                            operateperson);
                }
            }

            int out = busStockMapper.moveOut(item.getGoodsid(), transfer.getFromcustomerid(), qty);
            BizAssert.isTrue(out > 0,
                    "调出部门[" + fromName + "]的备件[" + goodsName + "]实时库存不足，无法调拨 "
                            + qty.stripTrailingZeros().toPlainString()
                            + " 件（可能已被其它业务占用，请确认库存后重试）");

            busStockMapper.moveIn(item.getGoodsid(), transfer.getTocustomerid(), qty);
        }

        operationLogSupport.write(BizModuleEnum.TRANSFER, "审核执行(真实移库)",
                "调拨单：" + id + "，" + fromName + " → " + toName
                        + "，明细 " + items.size() + " 条（已按部门结存真实扣减/增加库存）",
                operateperson);
    }

    @Override
    public void rejectTransfer(Integer id, String operateperson, String reason) {
        int rows = baseMapper.claimReject(id, operateperson, reason, new Date());
        BizAssert.isTrue(rows > 0, "该调拨单已处理，不能重复操作");

        operationLogSupport.write(BizModuleEnum.TRANSFER, "驳回",
                "驳回调拨单：" + id + "，原因：" + (reason == null ? "" : reason), operateperson);
    }

    @Override
    public void deleteTransfer(Integer id) {
        Transfer transfer = this.getById(id);
        BizAssert.notNull(transfer, "调拨单不存在");
        BizAssert.isTrue(TransferStatusEnum.PENDING.matches(transfer.getStatus()), "仅待审核的调拨单可删除");

        // v1.8.29：原子抢占删除（P2-1）。原实现 getById 校验后直接 removeById，
        // 两步之间审核执行（claimExecute 会真实 moveOut/moveIn 移库）可能提交，
        // 造成「单据已删、库存已按调拨调整」的账实不符。
        // 改为一条带状态条件的 DELETE 抢占：返回 0 说明该单已被并发执行/驳回/删除。
        int claimed = baseMapper.claimDelete(id);
        BizAssert.isTrue(claimed > 0, "该调拨单已被处理，请勿重复操作");
        // 抢占成功后再删明细，避免主表没删成却留下孤儿明细
        transferItemService.remove(new QueryWrapper<TransferItem>().eq("transferid", id));
        operationLogSupport.write(BizModuleEnum.TRANSFER, "删除",
                "删除调拨单：" + id, currentOperatorSupport.currentName("未知用户"));
    }

    // ===================== 内部工具 =====================

    /**
     * 批量填充调拨单的调出/调入部门名称（一次 IN 查询，消除循环 N+1）。
     *
     * @param records 分页结果记录集，为 null 或空时直接返回
     */
    private void fillCustomerNames(List<Transfer> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<Integer> cids = new HashSet<>();
        for (Transfer t : records) {
            if (t.getFromcustomerid() != null) {
                cids.add(t.getFromcustomerid());
            }
            if (t.getTocustomerid() != null) {
                cids.add(t.getTocustomerid());
            }
        }
        Map<Integer, String> cMap = nameFillSupport.customerNameMap(cids);
        for (Transfer t : records) {
            if (t.getFromcustomerid() != null) {
                t.setFromcustomername(cMap.get(t.getFromcustomerid()));
            }
            if (t.getTocustomerid() != null) {
                t.setTocustomername(cMap.get(t.getTocustomerid()));
            }
        }
    }

    /**
     * 查询部门名称用于日志描述（id 为空返回空串；仅日志场景调用，次数有限）。
     *
     * @param customerid 部门ID（bus_customer.id）
     * @return 部门名称或空串
     */
    private String customerName(Integer customerid) {
        if (customerid == null) {
            return "";
        }
        Customer c = customerService.getById(customerid);
        return c != null ? c.getCustomername() : "";
    }

    /**
     * v1.8.5（QA 第三轮 F11）：调拨部门可用性校验。
     * 真实部门必须在 bus_customer 存在；中心仓 999999 是虚拟仓（无主数据行）直接放行。
     *
     * @param customerid 部门ID
     * @return true = 可作为调出/调入方
     */
    private boolean isDepartmentAvailable(Integer customerid) {
        if (customerid == null) {
            return false;
        }
        if (customerid == 999999) {
            return true;
        }
        return customerService.getById(customerid) != null;
    }

    /**
     * 批量预取调出部门在「调拨执行前」的各商品结存余额。
     *
     * <p>配合 {@code periodDelta = 执行前余额 − 建单快照} 使用：一次 IN 查询替代循环内
     * 逐件 {@code getBalance}，把 N 条明细的 N 次数据库往返压缩为 1 次，
     * 同时缩短事务内持锁时间（调拨执行全程在事务中，减少往返即减少锁持有时长）。
     *
     * @param items      调拨明细（从中提取去重后的商品ID）
     * @param customerId 调出部门ID
     * @return 商品ID → 执行前结存数量；未持有该商品的 ID 不在 map 中（调用方按 0 处理）
     */
    private Map<Integer, BigDecimal> preloadFromBalances(List<TransferItem> items, Integer customerId) {
        if (items == null || items.isEmpty() || customerId == null) {
            return java.util.Collections.emptyMap();
        }
        Set<Integer> goodsIds = new java.util.HashSet<>();
        for (TransferItem item : items) {
            if (item != null && item.getGoodsid() != null) {
                goodsIds.add(item.getGoodsid());
            }
        }
        if (goodsIds.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        Map<Integer, BigDecimal> balanceMap = new java.util.HashMap<>(Math.max(16, goodsIds.size() * 2));
        for (Map<String, Object> row : busStockMapper.listBalances(goodsIds, customerId)) {
            Object goodsId = SqlRowReader.get(row, "goodsId");
            Object number = SqlRowReader.get(row, "number");
            if (!(goodsId instanceof Number)) {
                continue;
            }
            BigDecimal balance = BigDecimal.ZERO;
            if (number instanceof BigDecimal) {
                balance = (BigDecimal) number;
            } else if (number instanceof Number) {
                balance = BigDecimal.valueOf(((Number) number).doubleValue());
            }
            balanceMap.put(((Number) goodsId).intValue(), balance);
        }
        return balanceMap;
    }

    /**
     * 批量预取调出部门结存余额，并<b>保留"该部门无结存行 = null"语义</b>（供建单快照使用）。
     *
     * <p>与 {@link #preloadFromBalances} 的唯一差别：后者把"无结存行"归一为 0
     * （执行期算期间变动需要 0 基准），而建单快照必须原样保留 null——
     * {@code executeTransfer} 只对 {@code bookstock != null} 的明细计算期间变动，
     * 若把 null 写成 0，会把"该部门从未持有该商品"误判成"期间变动了 -0 件"以外的错误基准。
     *
     * @param items      调拨明细（取其 goodsid 去重）
     * @param customerId 调出部门ID
     * @return 商品ID → 结存余额；未持有该商品的明细不会有对应键（{@code get} 返回 null）
     */
    private Map<Integer, BigDecimal> preloadBalancesNullable(List<TransferItem> items, Integer customerId) {
        if (items == null || items.isEmpty() || customerId == null) {
            return java.util.Collections.emptyMap();
        }
        Set<Integer> goodsIds = new java.util.HashSet<>();
        for (TransferItem item : items) {
            if (item != null && item.getGoodsid() != null) {
                goodsIds.add(item.getGoodsid());
            }
        }
        if (goodsIds.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        Map<Integer, BigDecimal> balanceMap = new java.util.HashMap<>(Math.max(16, goodsIds.size() * 2));
        for (Map<String, Object> row : busStockMapper.listBalances(goodsIds, customerId)) {
            Object goodsId = SqlRowReader.get(row, "goodsId");
            if (!(goodsId instanceof Number)) {
                continue;
            }
            Object number = SqlRowReader.get(row, "number");
            balanceMap.put(((Number) goodsId).intValue(),
                    number instanceof Number ? BigDecimal.valueOf(((Number) number).doubleValue()) : null);
        }
        return balanceMap;
    }

    // v1.8.35（复查 L2）：删除私有 columnValue，统一走 SqlRowReader.get（单一实现源）。
    // 大小写不敏感取值语义由 SqlRowReader.lookup 承载，与此前行为一致。
}
