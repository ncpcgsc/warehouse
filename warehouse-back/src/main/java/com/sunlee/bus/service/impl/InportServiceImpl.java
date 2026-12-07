package com.sunlee.bus.service.impl;


import com.sunlee.bus.support.DeadlockRetry;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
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
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.mapper.OutportMapper;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.support.BizMonthUtils;
import com.sunlee.bus.support.BusNoGenerator;
import com.sunlee.bus.support.GoodsLockOrder;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.bus.vo.InportBatchVo;
import com.sunlee.bus.vo.InportVo;
import com.sunlee.sys.common.PayTypeConst;
import com.sunlee.sys.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`); (`goo 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-04-01
 */
@Service
@Transactional
public class InportServiceImpl extends ServiceImpl<InportMapper, Inport> implements IInportService {

    @Autowired
    private IGoodsService goodsService;

    /** v1.7.3：供应商存在性校验用（FK 未特化时裸 SQLException 会变成"数据库操作失败"） */
    @Autowired
    private com.sunlee.bus.service.IProviderService providerService;

    @Autowired
    private OutportMapper outportMapper;

    /** A-01 第二批：进货列表查询条件下沉；导出端点仍保留自己的 QueryWrapper，避免行为漂移。 */
    @Override
    public IPage<Inport> pageByCondition(long pageNo, long limit, InportVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：providerid/goodsid 等值 + inporttime 闭区间 + 倒序，空值不下发条件。 */
    static QueryWrapper<Inport> buildCondition(InportVo vo) {
        QueryWrapper<Inport> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getProviderid() != null && vo.getProviderid() != 0, "providerid", vo.getProviderid());
            qw.eq(vo.getGoodsid() != null && vo.getGoodsid() != 0, "goodsid", vo.getGoodsid());
            qw.ge(vo.getStartTime() != null, "inporttime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "inporttime", vo.getEndTime());
        }
        qw.orderByDesc("inporttime");
        return qw;
    }

    /**
     * 保存商品进货（原子增加库存）
     * @param entity 商品进货实体类
     * @return
     */
    @Override
    @DeadlockRetry
    public boolean save(Inport entity) {
        return saveInternal(entity, resolveProvider(entity.getProviderid()));
    }

    /**
     * v1.8.53 候选 / D-04：供应商解析的<b>唯一落点</b>。
     *
     * <p>沿用 v1.8.46（批次2 H2）的「单行只查一次供应商」语义：Provider 没有缓存切面
     * （BusinessCacheAspect 只覆盖 Customer / Goods），每次 getById 都是真实往返。
     * 本方法把「存在性校验 + 期初判定所需的实体」合并为一次查询，供逐行路径复用。
     *
     * @throws BusinessException 供应商不存在（避免 FK 抛裸 SQLException）
     */
    private com.sunlee.bus.entity.Provider resolveProvider(Integer providerid) {
        if (providerid == null) {
            return null;
        }
        com.sunlee.bus.entity.Provider provider = providerService.getById(providerid);
        if (provider == null) {
            throw new BusinessException("供应商不存在");
        }
        return provider;
    }

    /**
     * v1.8.53 候选 / D-04：单行入库内部实现（供应商已由调用方解析并传入）。
     *
     * <p>公开 {@link #save(Inport)} 解析一次后委派到这里；批量路径在循环外解析一次，
     * 循环内直接传同一实体，N 行由 N 次供应商 SELECT 降为 1 次。
     * 包级可见是为了让 Mockito spy 能桩掉这个方法，只对「解析次数」做行为断言。
     *
     * <p>校验链、月份推导、库存原子调整、落库顺序与改造前完全一致。
     */
    boolean saveInternal(Inport entity, com.sunlee.bus.entity.Provider provider) {
        Integer goodsId = entity.getGoodsid();
        BigDecimal number = entity.getNumber();
        if (goodsId == null || number == null || number.signum() <= 0) {
            throw new BusinessException("进货商品或数量不合法");
        }
        // v1.7.3：入库单价不得为负（负单价会让库存金额与盈利分析失真）；0 允许（赠品场景）
        if (entity.getInportprice() != null && entity.getInportprice().signum() < 0) {
            throw new BusinessException("入库单价不能为负数");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("进货商品不存在");
        }
        // v1.7.3：单据 ID 改业务编码（RK + yyyyMMddHHmmss + 秒内序号），落库前生成；
        // 历史 id 为自增数字字符串，varchar 列内两段格式共存
        if (entity.getId() == null || entity.getId().isBlank()) {
            entity.setId(BusNoGenerator.next(BusNoGenerator.PREFIX_INPORT, Clock.systemDefaultZone(),
                    key -> BusNoGenerator.parseSequence(baseMapper.maxIdByPrefix(key), key)));
        }
        // v1.8.33：所属月份 —— 显式值优先，为空则由入库时间推导。
        // 推导不出（时间也为 null）时明确拒绝：若兜底成"当前月"，该行会被归到另一个月份，
        // 进而在下一次"按月份导入"时被误清空。
        // v1.8.44：期初入库单（供应商名=期初）month 直接落「期初」，不参与自然月口径。
        String openingProvider = provider != null ? provider.getProvidername() : null;
        if (BizMonthUtils.isOpeningProvider(openingProvider)) {
            entity.setMonth(BizMonthUtils.OPENING_STOCK);
            // v1.8.56：期初单付款方式同步落「期初」——报表期初行(queryOpeningAmount)
            // 按 paytype='期初' 取数，月度入库汇总亦按该值排除期初。
            // 两处口径必须一致：month 管「按月份清空」的清空白名单，paytype 管报表归集。
            // 缺任一处都会让期初金额被误计入首个自然月、报表期初行显示为 0。
            // saveInternal 是单条/多商品/按月份导入三条写入路径的唯一汇聚点，一处设置全覆盖。
            entity.setPaytype(PayTypeConst.OPENING);
        } else {
            if (entity.getMonth() == null || entity.getMonth().isBlank()) {
                entity.setMonth(BizMonthUtils.derive(
                        entity.getInporttime() != null ? entity.getInporttime() : new Date()));
            }
            if (!BizMonthUtils.isValid(entity.getMonth())) {
                throw new BusinessException("所属月份格式不合法（应为 yyyyMM，如 202604）");
            }
        }
        // 原子增加库存（单条 SQL，并发安全）
        goodsService.adjustStock(goodsId, number, StockChangeTypeEnum.INPORT, "入库单");
        // 落库（id 已由生成器赋值）
        super.save(entity);
        return true;
    }

    /**
     * 更新商品进货（按差值原子调整库存）
     * @param entity 商品进货实体类
     * @return
     */
    @Override
    @DeadlockRetry
    public boolean updateById(Inport entity) {
        // v1.5.2: selectById 改为行级排他锁（SELECT ... FOR UPDATE）。
        // 原实现无锁读取旧值后按差值调账：两个并发改单读到同一 oldNumber、各算各的 delta，
        // 库存被调两次而单据只留一份终态（账实漂移）；且「改单 vs 退货」的
        // newNumber < returned 校验也存在交错窗口。退货（OutportServiceImpl.addOutport）
        // 本就锁同一行，此处加锁后两类操作天然串行化。
        Inport old = baseMapper.selectByIdForUpdate(entity.getId());
        if (old == null) {
            throw new BusinessException("进货记录不存在");
        }
        Integer goodsId = entity.getGoodsid();
        BigDecimal newNumber = entity.getNumber();
        if (goodsId == null || newNumber == null) {
            throw new BusinessException("进货商品或数量不合法");
        }
        // v1.5.1: 与 OutboundServiceImpl.updateById 对齐——数量必须为正数。原实现只判 null，
        // 允许改成 0 或负数：负数量让 delta 更负，把入库语义反转为额外扣减（库存凭空减少）。
        if (newNumber.signum() <= 0) {
            throw new BusinessException("入库数量必须大于 0");
        }
        // v1.5.1: 改单数量不得小于已退货数量——否则净入库(newNumber - returned)变负，
        // 「退货量大于入库量」的矛盾永久留账，后续删除该单时的净额回滚也随之失效。
        BigDecimal returned = outportMapper.sumReturnedByInportId(entity.getId());
        if (newNumber.compareTo(returned) < 0) {
            throw new BusinessException("入库数量不能小于已退货数量（已退 "
                    + returned.stripTrailingZeros().toPlainString() + " 件）");
        }
        // v1.5.1: 禁止修改商品：库存调整仅基于数量差值，改商品会导致旧商品库存未回补、新商品未扣减
        if (!goodsId.equals(old.getGoodsid())) {
            throw new BusinessException("不允许修改入库单的商品，请删除后重新录入");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("进货商品不存在");
        }
        // v1.7.3：供应商不存在时 FK 会抛裸 SQLException → 用户看到"数据库操作失败"，提前拦截
        if (entity.getProviderid() != null
                && providerService.getById(entity.getProviderid()) == null) {
            throw new BusinessException("供应商不存在");
        }
        // v1.8.56：期初单编辑守卫——按「编辑后的供应商」判定，命中期初即强制 paytype=期初。
        // 前端已删除付款方式输入项，改单不会携带该字段；若不显式设置，
        // MyBatis-Plus 全量更新会把存量已修复的「期初」覆盖成 null，报表期初行再次归零。
        Integer editProviderid = entity.getProviderid() != null ? entity.getProviderid() : old.getProviderid();
        com.sunlee.bus.entity.Provider editProvider = editProviderid == null
                ? null : providerService.getById(editProviderid);
        if (BizMonthUtils.isOpeningProvider(editProvider != null ? editProvider.getProvidername() : null)) {
            entity.setPaytype(PayTypeConst.OPENING);
            entity.setMonth(BizMonthUtils.OPENING_STOCK);
        }
        BigDecimal oldNumber = old.getNumber() != null ? old.getNumber() : BigDecimal.ZERO;
        // 库存变更 = 新数量 - 旧数量（正：增加；负：减少并校验实时库存）
        BigDecimal delta = newNumber.subtract(oldNumber);
        goodsService.adjustStock(goodsId, delta, StockChangeTypeEnum.INPORT, "入库单");
        super.updateById(entity);
        return true;
    }

    /**
     * v1.8.9 多商品入库（同一供应商一次入库多种商品）。
     *
     * <p><b>事务与原子性</b>：本类为 {@code @Transactional}，控制器经代理调用本方法即整体一个事务；
     * 任一行 {@link #saveInternal(Inport, com.sunlee.bus.entity.Provider)} 抛出
     * BusinessException（商品不存在/数量非法/单价为负）时，
     * 已落库行与已记账的 adjustStock（含流水）一并回滚，恒等式①不被破坏。
     *
     * <p><b>校验复用</b>：逐行调用 {@code saveInternal}，与单条入口
     * {@link #save(Inport)} 共用同一套校验链（商品存在、数量&gt;0、单价非负）
     * 与 RK 单号生成，不另造口径；仅把「供应商解析」按 D-04 上提到循环外，
     * 供应商与付款方式/时间等整单字段在本方法先行校验/兜底。
     */
    @Override
    @DeadlockRetry
    public String saveMultiGoodsBatch(InportBatchVo vo, String operator) {
        if (vo == null || vo.getProviderid() == null) {
            throw new BusinessException("请选择供应商");
        }
        // v1.8.53 / D-04：整单只解析一次供应商，循环内直接复用。
        // 原实现此处校验一次、随后每行 save 内又各查一次（N 行 = N+1 次供应商 SELECT），
        // 在 @DeadlockRetry 的整笔事务持锁期间被放大；现降为固定 1 次。
        com.sunlee.bus.entity.Provider provider = resolveProvider(vo.getProviderid());
        List<InportBatchVo.Item> items = vo.getItems();
        if (items == null || items.isEmpty()) {
            throw new BusinessException("请至少录入一行商品明细");
        }
        if (items.size() > 100) {
            throw new BusinessException("单次多商品入库明细不能超过 100 行");
        }
        Date inporttime = vo.getInporttime() != null ? vo.getInporttime() : new Date();
        String paytype = org.apache.commons.lang3.StringUtils.isNotBlank(vo.getPaytype())
                ? vo.getPaytype() : PayTypeConst.DEFAULT;
        String batchNo = BusNoGenerator.nextBatch(BusNoGenerator.PREFIX_INPORT_BATCH);
        // v1.8.53 / C-02：同一事务内必须按 goodsId 升序取锁，避免与并发单据交叉持锁死锁。
        // 用「原始下标」遍历以保留「第 N 行」错误定位（排序后的序号不能冒充 Excel 行号）。
        java.util.List<Integer> lockOrder = GoodsLockOrder.ascendingIndices(items, InportBatchVo.Item::getGoodsid);
        int row = 0;
        try {
            for (int idx : lockOrder) {
                row = idx + 1;
                InportBatchVo.Item item = items.get(idx);
                Inport inport = new Inport();
                inport.setProviderid(vo.getProviderid());
                inport.setGoodsid(item.getGoodsid());
                inport.setNumber(item.getNumber());
                inport.setInportprice(item.getInportprice());
                inport.setPaytype(paytype);
                inport.setInporttime(inporttime);
                inport.setOperateperson(operator);
                inport.setRemark(rowRemark(vo.getRemark(), item.getRemark()));
                inport.setBatchno(batchNo);
                saveInternal(inport, provider);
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

    /**
     * 删除进货记录（级联软删除退货记录并回滚库存）
     */
    @Override
    @DeadlockRetry
    public void deleteInport(String id) {
        if (id == null) {
            throw new BusinessException("进货记录ID不能为空");
        }
        // v1.5.2: 起始读取改为行级排他锁——已退货数量的统计必须在与退货写入互斥的
        // 临界区内完成，否则并发退货在「统计已退数」与「原子软删」之间提交时，
        // 净额回滚会用陈旧 returned 多扣库存。
        Inport inport = baseMapper.selectByIdForUpdate(id);
        if (inport == null) {
            throw new BusinessException("进货记录不存在");
        }
        // 先统计已退货数量（必须在软删除退货记录之前，否则 sum 的 isdelete=0 过滤会把已退记录漏掉）
        Integer goodsId = inport.getGoodsid();
        BigDecimal number = inport.getNumber() != null ? inport.getNumber() : BigDecimal.ZERO;
        BigDecimal returned = (goodsId != null && number.signum() > 0)
                ? outportMapper.sumReturnedByInportId(id) : BigDecimal.ZERO;
        // 原子软删主表作「并发删除守卫」：受影响行数=0 说明该单已被并发删除，
        // 不再级联软删与回滚库存，避免两个并发删除把库存重复扣减。
        int deleted = baseMapper.deleteById(id); // Inport 已配置 @TableLogic → UPDATE isdelete=1 WHERE id=? AND isdelete=0
        if (deleted == 0) {
            throw new BusinessException("该进货记录已被删除，请勿重复操作");
        }
        // 级联软删除该进货单关联的所有退货记录。
        // v1.5.2 修复：原写法 outportMapper.update(只set了isdelete的实体, wrapper)
        // 会生成「无 SET 子句」的非法 UPDATE（@TableLogic 字段被 MyBatis-Plus 从 SET 排除，
        // 而它是实体里唯一非空字段）→ 被 Druid 墙拦截，删单必然报"数据库操作失败"。
        // 改走 BaseMapper.delete(wrapper)：由 @TableLogic 自动展开为
        // UPDATE bus_outport SET isdelete=1 WHERE isdelete=0 AND inportid=?，语义等价且合法。
        QueryWrapper<Outport> outportWrapper = new QueryWrapper<>();
        outportWrapper.eq("inportid", id);
        outportMapper.delete(outportWrapper);
        // 回滚库存：仅扣回「实际未退供应商」的部分，避免已退货(退回供应商)数量被重复扣减。
        // 净入库量 = 入库数量 - 已退货数量；退货单删除时不反向调整库存，故此处用净额。
        if (goodsId != null && number.signum() > 0) {
            BigDecimal netNumber = number.subtract(returned);
            if (netNumber.signum() > 0) {
                // 删除入库单 → 把未退供应商部分的库存扣回（并发安全）
                goodsService.adjustStock(goodsId, netNumber.negate(), StockChangeTypeEnum.INPORT, "入库单删除");
            }
        }
    }

    // ==================== v1.8.33 按月份导入（导入前清空该月份） ====================

    @Override
    @DeadlockRetry
    public int importReplaceByMonths(List<Inport> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new BusinessException("本次导入没有可写入的数据，未清空任何历史数据");
        }
        // 清空范围与写入范围派生自同一份 rows（红线 37：成对清单单一数据源），
        // 二者互为逆操作，永不会出现"清空的月份 ≠ 导入的月份"的漂移。
        Set<String> months = new LinkedHashSet<>();
        for (Inport r : rows) {
            String m = r.getMonth();
            // v1.8.44：期初单（month='期初'）不参与按月份清空（方案 A）——跳过集合收集，
            // 但允许其随 rows 落库（由 save 处理）。非期初单月份必须为合法 yyyyMM。
            if (BizMonthUtils.isOpeningMonth(m)) {
                continue;
            }
            if (!BizMonthUtils.isValid(m)) {
                throw new BusinessException("存在月份为空或非法的入库行，未清空任何历史数据");
            }
            months.add(m);
        }
        // 闸门（红线 37 单一数据源，与 Controller 共用 BizMonthUtils.MAX_PURGE_MONTHS）：
        // 月份列若被误填成日期序列，清空范围会覆盖整库 —— 越界即拒绝且零数据变更
        if (months.size() > BizMonthUtils.MAX_PURGE_MONTHS) {
            throw new BusinessException("单次导入涉及 " + months.size() + " 个月份，超过上限 "
                    + BizMonthUtils.MAX_PURGE_MONTHS + " 个，请拆分文件后分次导入（未清空任何历史数据）");
        }
        // 先清空（净额冲销），再逐行写入；任一环节抛异常 → 整批回滚
        int purged = purgeByMonths(months);
        // v1.8.53 / C-02：写入循环按 goodsId 升序取锁（months 集合仍派生自原始 rows，顺序无关）。
        // v1.8.53 / D-04：按月份替换导入的 rows 可能跨多个供应商，按 providerid 缓存，
        // 每个供应商只解析一次（现场单月 2,337 行通常只有少数供应商，SELECT 次数
        // 由「行数级」降为「供应商数级」，且不再在 purge 后的持锁窗口里反复往返）。
        Map<Integer, com.sunlee.bus.entity.Provider> providerCache = new HashMap<>();
        for (Inport r : GoodsLockOrder.ascending(rows, Inport::getGoodsid)) {
            // 自调用：本方法经代理进入已建立事务，此处加入同一事务（不另起），
            // 任一行抛 BusinessException 时 purge 的冲销一并回滚。
            Integer pid = r.getProviderid();
            com.sunlee.bus.entity.Provider provider = pid == null
                    ? null : providerCache.computeIfAbsent(pid, this::resolveProvider);
            saveInternal(r, provider);
        }
        return purged;
    }

    /**
     * 清空指定月份的全部入库单：软删 + 按净额冲销库存，并级联软删其退货单。
     *
     * <p><b>批量化</b>：某月份可达数千行（现场 202601 有 2337 行），逐单走
     * {@link #deleteInport(String)} 会产生上万次往返。此处改为
     * 「1 次查单 + 1 次分组统计已退 + 按商品聚合冲销 + 2 次批量软删」，SQL 数量降为常数级。
     *
     * <p><b>顺序</b>（与 {@link #deleteInport(String)} 严格一致）：
     * ① 统计已退 → ② 级联软删退货单 → ③ 原子软删主表 → ④ 冲销库存。
     * 已退数量必须在软删<b>之前</b>统计，否则 {@code isdelete=0} 过滤会把退货记录漏掉，净额虚高。
     *
     * @return 被软删的入库单行数
     */
    int purgeByMonths(Collection<String> months) {
        if (months == null || months.isEmpty()) {
            return 0;
        }
        List<Inport> victims = baseMapper.selectActiveByMonths(months);
        if (victims.isEmpty()) {
            return 0;
        }
        List<String> ids = new ArrayList<>(victims.size());
        for (Inport v : victims) {
            ids.add(v.getId());
        }

        // ① 分组统计已退货数量（必须在软删之前）
        Map<String, BigDecimal> returnedMap = new HashMap<>();
        for (Map<String, Object> row : outportMapper.sumReturnedByInportIds(ids)) {
            returnedMap.put(SqlRowReader.string(row, "inportid"), SqlRowReader.decimal(row, "returned"));
        }
        // ② 按商品聚合净额：净入库 = 入库数量 − 已退货数量（已退部分不重复冲销）
        Map<Integer, BigDecimal> netByGoods = new LinkedHashMap<>();
        for (Inport v : victims) {
            Integer goodsId = v.getGoodsid();
            BigDecimal number = v.getNumber() != null ? v.getNumber() : BigDecimal.ZERO;
            if (goodsId == null || number.signum() <= 0) {
                continue;
            }
            BigDecimal net = number.subtract(returnedMap.getOrDefault(v.getId(), BigDecimal.ZERO));
            if (net.signum() <= 0) {
                continue;
            }
            netByGoods.merge(goodsId, net, BigDecimal::add);
        }

        // ③ 级联软删退货单 → ④ 原子软删主表
        outportMapper.logicDeleteByInportIds(ids);
        int deleted = baseMapper.logicDeleteByMonths(months);
        // 并发守卫：软删行数与查得行数不一致，说明期间有并发删除/新单插入。
        // 此时按旧快照冲销会多扣库存 → 直接回滚，让用户重试（比静默错账安全得多）。
        if (deleted != victims.size()) {
            throw new BusinessException("该月份数据在导入期间被其他操作修改，已自动撤销本次导入，请稍后重试");
        }
        // ⑤ 净额冲销（按商品聚合，每个商品一次 adjustStock）
        // v1.8.52 / C-02：先按 goodsId 升序再取锁。原顺序是 LinkedHashMap 的
        // 「明细首次出现顺序」，与其它单据的商品顺序无关；两张单据若以相反顺序
        // 处理同一对商品，就会交叉持锁形成死锁环路。升序取锁使环路在结构上不可能。
        List<Map.Entry<Integer, BigDecimal>> netEntries = new ArrayList<>(netByGoods.entrySet());
        netEntries.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Integer, BigDecimal> e : netEntries) {
            goodsService.adjustStock(e.getKey(), e.getValue().negate(),
                    StockChangeTypeEnum.INPORT, "导入清空");
        }
        return deleted;
    }

}
