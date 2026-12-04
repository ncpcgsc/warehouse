package com.sunlee.bus.service.impl;

import com.sunlee.bus.support.DeadlockRetry;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.support.GoodsLockOrder;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.PaginationUtil;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Requisition;
import com.sunlee.bus.entity.RequisitionItem;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.enums.PermCodeEnum;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.RequisitionMapper;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IRequisitionItemService;
import com.sunlee.bus.service.IRequisitionService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.support.OperationLogSupport;
import com.sunlee.bus.support.PriceResolver;
import com.sunlee.bus.support.PrivilegeSupport;
import com.sunlee.bus.vo.RequisitionVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.PayTypeConst;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
public class RequisitionServiceImpl extends com.baomidou.mybatisplus.extension.service.impl.ServiceImpl<RequisitionMapper, Requisition> implements IRequisitionService {

    @Autowired
    private IRequisitionItemService itemService;

    @Autowired
    private IOutboundService outboundService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    /**
     * v1.8.53 候选 / T-04：统一走 afterCommit 异步日志支撑。
     * 原实现直接 {@code operationLogService.save(opLog)}，在本类类级 @Transactional
     * 的主业务事务内同步 INSERT —— 既延长行锁持有时间（与 CON-11 目标相反），
     * 又与 Controller 的 @OpLog 对「确认出库」形成双写。
     */
    @Autowired
    private OperationLogSupport operationLogSupport;

    /**
     * 权限判定支撑组件。
     *
     * <p>2026-09-06 去重：本类原先自带 {@code isKeeperOrSuper} / {@code isKeeper} 两个私有方法，
     * 与 {@code TransferServiceImpl} 的同名判定逐行重复（超管判断 → 查角色 → 批量查权限 → 按
     * percode 求交集）。两份实现并存意味着并发优化/缓存策略的任何改动都要改两处，且极易分叉。
     * 现统一委托 {@link PrivilegeSupport} + {@link PermCodeEnum#REQUISITION_CONFIRM}，
     * 判定语义逐条等价（超管放行、按 percode 求交集、批量 IN 查询）。
     */
    @Autowired
    private PrivilegeSupport privilegeSupport;

    @Autowired
    private NameFillSupport nameFillSupport;

    /**
     * v1.8.60 / PRICE-01：默认单价唯一解析入口。
     *
     * <p>此前本类两处（保存申请、确认出库）都直接回落商品档案价字段，而现场该字段全为 NULL，
     * 导致领料确认生成的出库单单价退化为 0、金额列恒为 0，且与出库页面（v1.8.58 已改为
     * 加权平均入库价）口径不一致。现统一走 {@link PriceResolver}。
     */
    @Autowired
    private PriceResolver priceResolver;

    @Override
    public void saveRequisition(Requisition requisition) {
        User user = WebUtils.currentUserOrNull();
        // 非库管员/超管，强制本部门，确保「各部门只能提自己部门的申请」
        enforceDeptScope(requisition, user);
        if (requisition.getCustomerid() == null) {
            throw new BusinessException("请选择领用部门");
        }
        if (CollectionUtils.isEmpty(requisition.getItems())) {
            throw new BusinessException("请至少添加一项备件");
        }
        // v1.8.32 P3-3：明细上限。同 Transfer 的理由（领料确认出库要走 adjustStock 5 参路径）
        if (requisition.getItems().size() > 500) {
            throw new BusinessException("单次领料明细不能超过 500 行");
        }
        String applyuser = user != null ? user.getName() : "未知用户";
        requisition.setApplyuser(applyuser);
        requisition.setApplytime(new Date());
        requisition.setStatus(0);
        this.save(requisition);

        // 2026-08-07: 预查询全部商品，消灭 goodsService.getById 的 N+1
        Set<Integer> gidSet = requisition.getItems().stream()
                .map(RequisitionItem::getGoodsid)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Integer, Goods> goodsMap = gidSet.isEmpty()
                ? java.util.Collections.emptyMap()
                : goodsService.listByIds(gidSet).stream()
                    .collect(Collectors.toMap(Goods::getId, Function.identity()));
        // v1.8.60 / PRICE-01：整批预取默认单价（加权平均入库价 → 档案价），避免逐行查询。
        // 与确认出库阶段共用同一口径；无任何价格来源的商品不出现在 map 中（fail-closed）。
        Map<Integer, BigDecimal> priceMap = priceResolver.resolveMap(gidSet);

        // 先完成校验与字段填充，最后批量落库（saveBatch 一次批量提交，替代循环逐条插入）
        for (RequisitionItem item : requisition.getItems()) {
            if (item.getGoodsid() == null || item.getNumber() == null || item.getNumber().signum() <= 0) {
                throw new BusinessException("备件或数量不合法");
            }
            Goods goods = goodsMap.get(item.getGoodsid());
            if (goods == null) {
                throw new BusinessException("备件不存在");
            }
            // 出库价默认取统一口径的默认单价（v1.8.60：不再直接读档案价字段）
            if (item.getSaleprice() == null) {
                BigDecimal resolved = priceMap.get(item.getGoodsid());
                if (resolved != null) {
                    item.setSaleprice(resolved);
                }
            }
            item.setRequisitionid(requisition.getId());
        }
        itemService.saveBatch(requisition.getItems());
        writeLog("提交", "提交出库申请单：" + requisition.getId() + "，部门：" + customerName(requisition.getCustomerid()), applyuser);
    }

    @Override
    @DeadlockRetry
    public void confirmRequisition(Integer id, String operateperson) {
        // 并发安全：原子抢占，仅当 status=0 时置为 1；受影响行数=0 表示该单已被其它线程处理
        Date now = new Date();
        int rows = baseMapper.claimConfirm(id, operateperson, now);
        if (rows == 0) {
            throw new BusinessException("该申请单已处理，不能重复确认");
        }
        // 抢占成功后读取单据（此时 status 已为 1，但业务数据未变）
        Requisition req = this.getById(id);
        if (req == null) {
            throw new BusinessException("申请单不存在");
        }
        // v1.8.53 / C-02：明细按 goodsId 升序取锁（在内存排序，与另外 5 条路径同一口径）。
        List<RequisitionItem> items = GoodsLockOrder.ascending(
                itemService.list(new QueryWrapper<RequisitionItem>().eq("requisitionid", id)),
                RequisitionItem::getGoodsid);
        if (CollectionUtils.isEmpty(items)) {
            throw new BusinessException("申请单无明细");
        }

        // 2026-08-07: 预查询全部商品，消灭循环里的 N+1 getById
        Set<Integer> gidSet = items.stream()
                .map(RequisitionItem::getGoodsid)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Integer, Goods> goodsMap = gidSet.isEmpty()
                ? java.util.Collections.emptyMap()
                : goodsService.listByIds(gidSet).stream()
                    .collect(Collectors.toMap(Goods::getId, Function.identity()));
        // v1.8.60 / PRICE-01：与保存阶段同一口径的默认单价（加权平均入库价 → 档案价）
        Map<Integer, BigDecimal> priceMap = priceResolver.resolveMap(gidSet);

        // 逐条生成出库记录：必须保留逐条 outboundService.save() 以触发每笔的库存原子扣减
        // （adjustStock 不能简单的合批，因为它依赖于 DB 实时库存做并发校验）
        // 单一事务包裹：失败时整批回滚（claimConfirm 的 status 也会随事务回滚，可安全重试）
        for (RequisitionItem item : items) {
            Goods goods = goodsMap.get(item.getGoodsid());
            if (goods == null) {
                throw new BusinessException("备件不存在");
            }
            Outbound sales = new Outbound();
            sales.setCustomerid(req.getCustomerid());
            sales.setGoodsid(item.getGoodsid());
            sales.setNumber(item.getNumber());
            // v1.8.60 / PRICE-01：优先用申请单上已填单价，其次统一口径默认单价。
            // 两者皆无时仍回落 0（<b>不阻断确认</b>）—— 与历史行为一致，避免「无价商品无法领料」；
            // 该残留已在审查报告中登记，若要改为 fail-closed 需业务确认（会影响领料可用性）。
            BigDecimal resolvedPrice = priceMap.get(item.getGoodsid());
            sales.setSaleprice(item.getSaleprice() != null ? item.getSaleprice()
                    : (resolvedPrice != null ? resolvedPrice : BigDecimal.ZERO));
            sales.setPaytype(PayTypeConst.DEFAULT);
            sales.setSalestime(now);
            sales.setOperateperson(operateperson);
            sales.setRemark(item.getRemark());
            // 领料确认出库：流水类型记为 REQUISITION，与直接出库区分，
            // 使库存流水账能回答"这批货是被哪个部门领走的"
            outboundService.saveWithType(sales, StockChangeTypeEnum.REQUISITION);
        }
        writeLog("确认出库", "确认出库申请单：" + id + "，部门：" + customerName(req.getCustomerid()), operateperson);
    }

    @Override
    public void rejectRequisition(Integer id, String operateperson, String reason) {
        // 并发安全：原子抢占，仅当 status=0 时置为 2；受影响行数=0 表示已被其它线程处理
        int rows = baseMapper.claimReject(id, operateperson, reason, new Date());
        if (rows == 0) {
            throw new BusinessException("该申请单已处理，不能重复操作");
        }
        writeLog("驳回", "驳回出库申请单：" + id + "，原因：" + (reason == null ? "" : reason), operateperson);
    }

    @Override
    public DataGridView loadAllRequisition(RequisitionVo vo) {
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆；
        // 页号兜底为 1，每页上限 500（与 Stocktaking/Transfer 对齐）
        int safePage = PaginationUtil.safePage(vo.getPage());
        long safeLimit = PaginationUtil.safeLimit(vo.getLimit(), 10);
        IPage<Requisition> page = new Page<>(safePage, safeLimit);
        QueryWrapper<Requisition> qw = new QueryWrapper<>();
        User user = WebUtils.currentUserOrNull();
        boolean allScope = isKeeperOrSuper(user);
        if (!allScope) {
            // 部门用户：仅看本部门的申请
            Integer cid = user != null ? user.getCustomerid() : null;
            qw.eq("customerid", cid != null ? cid : -1);
        } else {
            qw.eq(vo.getCustomerid() != null && vo.getCustomerid() != 0, "customerid", vo.getCustomerid());
        }
        qw.eq(vo.getStatus() != null, "status", vo.getStatus());
        qw.ge(vo.getStartTime() != null, "applytime", vo.getStartTime());
        qw.le(vo.getEndTime() != null, "applytime", vo.getEndTime());
        qw.orderByDesc("applytime");
        IPage<Requisition> res = this.page(page, qw);
        if (!CollectionUtils.isEmpty(res.getRecords())) {
            Map<Integer, String> cMap = nameFillSupport.customerNameMap(
                    NameFillSupport.collectIds(res.getRecords(), Requisition::getCustomerid));
            NameFillSupport.apply(res.getRecords(), cMap, Requisition::getCustomerid, Requisition::setCustomername);
        }
        return new DataGridView(res.getTotal(), res.getRecords());
    }

    @Override
    public List<RequisitionItem> loadItems(Integer requisitionid) {
        List<RequisitionItem> items = itemService.list(new QueryWrapper<RequisitionItem>().eq("requisitionid", requisitionid));
        fillGoodsInfo(items);
        return items;
    }

    /**
     * v1.8.52 / Q-01：批量取明细，查询次数固定为 2。
     *
     * <p>原 Controller 在循环里逐单调 {@code loadItems}，每单 2 次查询，
     * N 单 = 2N+ 次往返。本实现改为「一次 IN 取全部明细 + 一次 listByIds 回填商品」，
     * 与批量 N 无关。
     *
     * <p>顺序契约：返回 Map 的键顺序 = 入参顺序；每个单据内明细按 id 升序
     * （显式 ORDER BY，避免 N 次单查时隐式的主键扫描顺序在合并后漂移）。
     */
    @Override
    public Map<Integer, List<RequisitionItem>> loadItemsBatch(java.util.Collection<Integer> requisitionids) {
        if (CollectionUtils.isEmpty(requisitionids)) {
            return java.util.Collections.emptyMap();
        }
        // 请求的每个 ID 都先占位，保证「无明细的单据」映射为空列表而非缺键，
        // 前端按 ID 取用时无需 null 判断。
        Map<Integer, List<RequisitionItem>> result = new java.util.LinkedHashMap<>();
        for (Integer id : requisitionids) {
            if (id != null) {
                result.putIfAbsent(id, new java.util.ArrayList<>());
            }
        }
        if (result.isEmpty()) {
            return result;
        }
        // 查询 1：一次 IN 取全部明细
        List<RequisitionItem> all = itemService.list(new QueryWrapper<RequisitionItem>()
                .in("requisitionid", result.keySet())
                .orderByAsc("id"));
        if (CollectionUtils.isEmpty(all)) {
            return result;
        }
        // 查询 2（在 fillGoodsInfo 内）：一次 listByIds 回填商品
        fillGoodsInfo(all);
        for (RequisitionItem item : all) {
            List<RequisitionItem> bucket = result.get(item.getRequisitionid());
            if (bucket != null) {
                bucket.add(item);
            }
        }
        return result;
    }

    /**
     * 一次 listByIds 回填商品名/规格/编码。单条与批量路径共用，
     * 保证两条路径的查询次数都固定为 1（明细查询另计）。
     */
    private void fillGoodsInfo(List<RequisitionItem> items) {
        if (CollectionUtils.isEmpty(items)) {
            return;
        }
        Set<Integer> gids = items.stream().map(RequisitionItem::getGoodsid).filter(Objects::nonNull).collect(Collectors.toSet());
        if (gids.isEmpty()) {
            return;
        }
        Map<Integer, Goods> gMap = goodsService.listByIds(gids).stream()
                .collect(Collectors.toMap(Goods::getId, Function.identity()));
        for (RequisitionItem item : items) {
            Goods g = gMap.get(item.getGoodsid());
            if (g != null) {
                item.setGoodsname(g.getGoodsname());
                item.setSize(g.getSize());
                item.setProductcode(g.getProductcode());
            }
        }
    }

    @Override
    public void deleteRequisition(Integer id) {
        Requisition req = this.getById(id);
        if (req == null) {
            throw new BusinessException("申请单不存在");
        }
        User user = WebUtils.currentUserOrNull();
        // 数据权限：非库管员/超管只能删除本部门申请单（原先无归属校验，存在越权删除）
        assertDeptWritable(req, user);
        if (req.getStatus() != 0 && req.getStatus() != 2) {
            throw new BusinessException("已出库申请单不可删除");
        }
        // v1.8.29：原子抢占删除（P2-1）。原实现 getById 校验后直接 removeById，
        // 两步之间 claimConfirm 可能已确认出库并扣减库存，造成
        // 「申请单已删、库存已扣」的账实不符。
        // 改为一条带状态条件的 DELETE 抢占：返回 0 说明该单已被并发确认/删除。
        int claimed = baseMapper.claimDelete(id);
        if (claimed == 0) {
            throw new BusinessException("该申请单已被处理，请勿重复操作");
        }
        // 抢占成功后再删明细，避免主表没删成却留下孤儿明细
        itemService.remove(new QueryWrapper<RequisitionItem>().eq("requisitionid", id));
        writeLog("删除", "删除出库申请单：" + id, user != null ? user.getName() : "未知用户");
    }

    // ===================== 内部工具 =====================

    private void enforceDeptScope(Requisition req, User user) {
        if (user == null) {
            return;
        }
        if (Constast.USER_TYPE_SUPER.equals(user.getType())) {
            return;
        }
        if (privilegeSupport.hasPermission(user, PermCodeEnum.REQUISITION_CONFIRM)) {
            // 库管员可代任意部门提交
            return;
        }
        if (user.getCustomerid() == null) {
            throw new BusinessException("当前账号未绑定领用部门，请联系管理员");
        }
        req.setCustomerid(user.getCustomerid());
    }

    /**
     * 判定用户是否属于"库管员或超管"（可查看/操作全部部门的申请单）。
     */
    private boolean isKeeperOrSuper(User user) {
        return privilegeSupport.isSuperOrPermitted(user, PermCodeEnum.REQUISITION_CONFIRM);
    }

    /**
     * 删除申请单前的数据权限校验：非库管员/超管只能删除<b>本部门</b>的申请单。
     *
     * <p>漏洞背景：{@code requisition:delete} 权限同时授予了"库管员"与"部门领料员"两个角色
     * （见 {@code mysql/update_requisition.sql} 的角色授权），前端列表又会按部门过滤，
     * 因此界面上看不到越权入口；但接口层原先没有任何归属校验，部门 A 的用户只要知道
     * 单据 ID 即可删除部门 B 的申请单（水平越权 / IDOR）。
     */
    private void assertDeptWritable(Requisition req, User user) {
        if (isKeeperOrSuper(user)) {
            return;
        }
        Integer userDept = user != null ? user.getCustomerid() : null;
        if (userDept == null || !userDept.equals(req.getCustomerid())) {
            throw new BusinessException("无权操作其它部门的出库申请单");
        }
    }

    private String customerName(Integer customerid) {
        if (customerid == null) {
            return "";
        }
        Customer c = customerService.getById(customerid);
        return c != null ? c.getCustomername() : "";
    }

    /**
     * 领料单据操作的统一日志入口（提交 / 确认出库 / 驳回 / 删除）。
     *
     * <p>v1.8.53 候选 / T-04：收敛到 {@link OperationLogSupport}，日志在事务结束后的
     * 有界线程池里写，不再占用主事务连接；Controller 侧重复的 @OpLog 已同步移除，
     * 一次确认出库只留 1 条日志。
     */
    private void writeLog(String type, String desc, String operator) {
        operationLogSupport.write(BizModuleEnum.REQUISITION, type, desc, operator);
    }
}
