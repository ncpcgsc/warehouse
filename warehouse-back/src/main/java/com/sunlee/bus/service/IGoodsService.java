package com.sunlee.bus.service;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.vo.GoodsVo;

import java.util.List;

/**
 * 库存变更方向：正数表示入库（增加库存），负数表示出库（扣减库存）。
 */

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`) 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-20
 */
public interface IGoodsService extends IService<Goods> {

    /** A-01 第二批：商品分页查询条件由 Controller 下沉至此（page/limit 夹紧仍留 Controller）。 */
    IPage<Goods> pageByCondition(long pageNo, long limit, GoodsVo vo);

    /**
     * 根据商品id删除商品
     * @param id
     */
    void deleteGoodsById(Integer id);

    /** 新增商品：库存初值与图片绑定由服务层负责。 */
    void saveGoods(GoodsVo goodsVo);

    /** 修改商品：保留库存、绑定新图片并在提交后清理旧图片。 */
    void updateGoods(GoodsVo goodsVo);

    /**
     * 加载所有的库存预警商品
     * @return
     */
    List<Goods> loadAllWarning();

    /**
     * v1.8.60 / PERF-01：预警 TopN（服务端排序 + LIMIT）。
     *
     * @param limit 返回行数上限（调用方须先夹紧；<=0 时由本方法夹到 1）
     * @return 已按「缺货优先 → 库存/安全库存比值升序 → id 升序」排好序的前 limit 行
     */
    List<Goods> loadWarningTop(int limit);

    /**
     * v1.8.60 / PERF-01：预警总数（与 {@link #loadWarningTop(int)} 同一过滤条件）。
     */
    long countWarning();

    /**
     * 原子调整库存（带并发安全）：
     * delta > 0 入库；delta < 0 出库并按数据库实时库存原子校验，库存不足时抛出异常。
     * 该操作走单条 SQL (number +/- delta WHERE number >= ...) 避免并发超卖。
     * 适用于：新增/删除出入库单与退库的全部场景——库存差异均可由此方法覆盖。
     *
     * <p>本重载不携带业务来源，流水类型记为 {@link com.sunlee.bus.enums.StockChangeTypeEnum#OTHER}。
     * 需要让库存流水可追溯具体业务时，请改用
     * {@link #adjustStock(Integer, BigDecimal, com.sunlee.bus.enums.StockChangeTypeEnum, String)}。
     *
     * <p>v1.5.4 起保留 int 兼容重载（内部转为 BigDecimal），新代码请直接用 BigDecimal 版本。
     */
    void adjustStock(Integer goodsId, int delta);

    /**
     * 原子调整库存（小数数量入口，v1.5.4）。
     * 语义与 {@link #adjustStock(Integer, int)} 完全一致，delta 支持两位小数。
     */
    void adjustStock(Integer goodsId, BigDecimal delta);

    /**
     * 原子调整库存（带来源标注）。
     *
     * <p>相对 {@link #adjustStock(Integer, int)} 多做两件事：
     * <ol>
     *   <li><b>记账</b>：在同一事务内往 {@code bus_stock_flow} 写一笔带类型的流水。
     *       盘点期间变动冲销依赖该账本按类型聚合（见
     *       {@link com.sunlee.bus.enums.StockChangeTypeEnum#isPeriodDeltaExcluded()}）；</li>
     *   <li><b>同步部门结存</b>：按同一 delta 调整中心仓（{@code customer_id=999999}）结存，
     *       维持恒等式 {@code SUM(bus_stock.number) == SUM(bus_goods.number)}。
     *       该恒等式一旦破坏，调拨 {@code moveOut} 的余额守卫就会基于虚高余额放行超发。</li>
     * </ol>
     *
     * @param goodsId    商品ID
     * @param delta      带符号变动量
     * @param changeType 变动类型（写入流水，供盘点期间变动聚合过滤）
     * @param sourceNo   来源单号/单据ID，可为 null
     */
    void adjustStock(Integer goodsId, BigDecimal delta, StockChangeTypeEnum changeType, String sourceNo);

    /**
     * 原子调整库存（带来源标注 + <b>指定发货仓位</b>）——「出库/退库区分部门」的入口。
     *
     * <p>与上一重载的差别只在 {@code deptId}：
     * <ul>
     *   <li>{@code null} —— 自动分配：中心仓优先，不足时按持有量级联扣减其它仓位；</li>
     *   <li>非空 —— <b>严格从该仓位</b>扣减/回加，<b>不做级联</b>；结存不足直接抛业务异常
     *       并给出该仓位的可用数量，绝不静默改换发货仓位。</li>
     * </ul>
     *
     * <p>两种模式都维持恒等式 {@code SUM(bus_stock.number) == SUM(bus_goods.number)}：
     * 变动量同为 {@code delta}，只是落在不同的仓位行上。
     *
     * @param goodsId    商品ID
     * @param delta      带符号变动量
     * @param changeType 变动类型（写入流水）
     * @param sourceNo   来源单号/单据ID，可为 null
     * @param deptId     发货/收货仓位ID（{@code bus_customer.id}，总库=999999）；null 表示自动分配
     */
    void adjustStock(Integer goodsId, BigDecimal delta, StockChangeTypeEnum changeType,
                     String sourceNo, Integer deptId);

    /**
     * 校验商品编码是否重复（排除指定商品ID，新增时传 null）。
     * @param productcode 商品编码
     * @param excludeId   排除的商品ID（更新自身时传入，避免误判）
     * @return true 表示已存在重复编码
     */
    boolean isProductCodeExists(String productcode, Integer excludeId);

    // ===================== v1.8.52 / A-02：从 GoodsController 下沉的查询入口 =====================
    //
    // 这 4 个查询此前由 GoodsController **直接 @Autowired GoodsMapper** 调用，
    // 使 Controller 越过 Service 直连数据层。下沉到 Service 后调用链恢复
    // Controller → Service → Mapper，与项目其余 13 个 Controller 一致。
    // =====================================================================================

    /**
     * 该商品编码是否已被「已逻辑删除」的商品占用。
     *
     * <p>唯一索引 {@code uk_productcode} 包含逻辑删行，已删商品会永久占用编码；
     * 调用方据此给出可读提示，而不是让保存撞上索引报裸「添加失败」。
     *
     * @return {@code true} 表示已被删行占用，需更换编码或先恢复原商品
     */
    boolean isProductCodeOccupiedByDeleted(String productcode);

    /**
     * 下拉/选择器用的轻量商品列表（仅投影前端实际访问的字段）。
     *
     * @param available 可用状态筛选（{@code Constast.AVAILABLE_TRUE} 等）
     */
    List<com.sunlee.bus.vo.GoodsSelectVo> loadAllForSelect(Integer available);

    /**
     * 出库/领料选货弹窗「现有库存」行集合（账面口径 {@code bus_goods.number}）。
     *
     * @param keyword 名称/编码/规格模糊（可空 = 全部）
     * @param limit   每页条数
     * @param offset  偏移量
     */
    List<java.util.Map<String, Object>> selectCurrentStockForOutbound(String keyword, int limit, int offset);

    /**
     * 与 {@link #selectCurrentStockForOutbound} 配套的总数统计（分页用）。
     */
    long countCurrentStockForOutbound(String keyword);

    /**
     * v1.8.58：批量取「出库默认价」——有效入库单加权均价；
     * 无有效入库单时回落到商品档案价 {@code bus_goods.price}。
     *
     * @param goodsIds 商品 ID 列表（调用方去重；空列表返回空 Map）
     * @return goodsId → 默认单价；无任何价格来源的商品不出现在结果中
     */
    java.util.Map<Integer, BigDecimal> weightedAvgInportPriceMap(List<Integer> goodsIds);
}
