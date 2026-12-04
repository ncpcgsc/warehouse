package com.sunlee.bus.mapper;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.Goods;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`) Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-03-20
 */
public interface GoodsMapper extends BaseMapper<Goods> {

    // v1.8.35（复查 N3）：删除 deleteSaleByGoodsId / deleteSaleBackByGoodsId /
    // deleteInportByGoodsId / deleteOutportByGoodsId 四个「按商品软删单据」方法。
    // 原因：deleteGoodsById 的引用计数守卫（countGoodsReferencesByGoodsId）已在
    // 存在任何 isdelete=0 单据时抛异常拦截，这四段 update 在放行时必然影响 0 行，
    // 属不可达死代码；且「随主数据软删单据」违反红线 7（单据是凭证）。
    // 同义的批量版 deleteSaleByGoodsIds / deleteSaleBackByGoodsIds 仍被
    // ProviderServiceImpl（按供应商删除）使用，予以保留。

    /**
     * 根据商品id删除该商品的库存批次（v1.7.5 补漏）。
     *
     * <p><b>为什么需要</b>：{@code deleteGoodsById} 的级联清单原先只有出库/退库/入库/退供四张单据表，
     * 漏了 {@code bus_stock_batch}。商品删除后批次行成为<b>孤儿批次</b>：其 {@code remain_number}
     * 仍计入「Σ批次余量」，使批次账与账面库存对不上（v1.7.5 实测残留 5 条、余量 120）。
     * 批次是商品的从属记录，商品不存在时批次无任何业务含义，故跟随商品一并物理删除。
     *
     * <p><b>v1.8.0 说明</b>：FIFO 分批出库已移除，批次表降级为<b>历史留档</b>（不再产生新行）。
     * 本级联删除保留 —— 它是纯数据卫生：让历史批次行随商品一起消失，
     * 避免留下永久的孤儿数据。
     *
     * @param id 商品ID
     */
    @org.apache.ibatis.annotations.Delete("DELETE FROM bus_stock_batch WHERE goods_id = #{goodsid}")
    int deleteBatchByGoodsId(@Param("goodsid") Integer id);

    /**
     * 清理某商品的零值结存行（v1.7.5 补漏）。
     *
     * <p><b>为什么需要</b>：{@code deleteGoodsById} 的守卫只要求「非零结存」为 0，
     * 但 {@code number = 0} 的结存行仍会残留 —— 商品删除后即为<b>孤儿结存</b>
     * （破坏 {@code bus_stock LEFT JOIN bus_goods ON g.id = s.goods_id} 为空的约定）。
     * 仅删除数量恰为 0 的行，任何非零结存都会被上游守卫拦下，不会走到这里。
     *
     * @param id 商品ID
     * @return 受影响行数
     */
    @org.apache.ibatis.annotations.Delete("DELETE FROM bus_stock WHERE goods_id = #{goodsid} AND number = 0")
    int deleteZeroStockByGoodsId(@Param("goodsid") Integer id);

    /**
     * 根据客户id删除商品销售
     * @param id    客户id
     */
    void deleteSaleByCustomerId(Integer id);

    /**
     * 根据客户id删除商品销售退货信息
     * @param id    客户id
     */
    void deleteSaleBackByCustomerId(Integer id);

    /**
     * 2026-08-07: 批量根据商品id软删除商品出库信息（IN 查询，消除 N+1）
     */
    void deleteSaleByGoodsIds(@Param("goodsIds") List<Integer> goodsIds);

    /**
     * 2026-08-07: 批量根据商品id软删除商品销售退货信息
     */
    void deleteSaleBackByGoodsIds(@Param("goodsIds") List<Integer> goodsIds);

    /**
     * 加载所有库存预警商品
     */
    List<Goods> loadAllWarning();

    /**
     * v1.8.60 / PERF-01：预警 TopN（服务端排序 + LIMIT）。
     *
     * <p>排序口径与前端 {@code sortedWarningGoods} 逐条等价：缺货优先 → 库存/安全库存比值升序 → id 升序。
     * 投影与 {@link #loadAllWarning()} 一致（providername 由 {@code fillProviderNames} 回填）。
     *
     * @param limit 返回行数上限（调用方必须先经 {@code PaginationUtil.safeLimit} 夹紧）
     */
    List<Goods> loadWarningTop(@Param("limit") int limit);

    /**
     * v1.8.60 / PERF-01：预警总数（与 {@link #loadWarningTop(int)} 同一过滤条件）。
     */
    long countWarning();

    /**
     * 原子增加库存：number = number + delta（单条 SQL，并发安全）。
     * delta 可为负，用于强制回滚场景（不做库存校验）。
     */
    @Update("UPDATE bus_goods SET number = number + #{delta} WHERE id = #{id}")
    int increaseStock(@Param("id") Integer id, @Param("delta") BigDecimal delta);

    /**
     * 原子扣减库存：number = number - amount，且要求 number >= amount。
     * 返回受影响行数；若库存不足（0 行）说明扣减失败。
     */
    @Update("UPDATE bus_goods SET number = number - #{amount} WHERE id = #{id} AND number >= #{amount}")
    int decreaseStock(@Param("id") Integer id, @Param("amount") BigDecimal amount);

    /**
     * 读取商品当前余额（可为 {@code NULL}，DDL 中 number 允许为空）。
     *
     * <p>用途：库存原子调整成功后取"变动后余额"，写入 {@code bus_stock_flow.after_number}，
     * 使库存流水账能自证（{@code after − change} 即变动前余额）。
     * <b>不可用于库存校验</b>——校验必须用 {@link #decreaseStock} 的单条 SQL 守卫，
     * 先查后改在并发下会超卖。
     *
     * @param id 商品ID
     * @return 当前余额，或 {@code null}（商品不存在 / number 为 NULL）
     */
    @Select("SELECT number FROM bus_goods WHERE id = #{id}")
    BigDecimal getStockNumber(@Param("id") Integer id);

    /**
     * 统计某部门（customerid）下未删除的出库流水条数（删除部门前校验库存账目）。
     */
    @Select("SELECT COUNT(*) FROM bus_sales WHERE customerid = #{customerid} AND isdelete = 0")
    long countSaleByCustomerId(@Param("customerid") Integer customerid);

    /**
     * 统计某分类下未删除的商品数量（删除分类前校验引用，避免商品分类悬空）。
     */
    @Select("SELECT COUNT(*) FROM bus_goods WHERE categoryid = #{categoryid} AND isdelete = 0")
    long countGoodsByCategoryId(@Param("categoryid") Integer categoryid);

    /**
     * 一次性统计某供应商名下商品被"单据明细"引用的次数（调拨/盘点/领料）。
     *
     * <p><b>为什么需要</b>：{@code ProviderMapper#deleteGoodsByProviderId} 是<b>物理 DELETE</b>，
     * 会连带删除商品行；若这些商品已被调拨单/盘点单/领料单的明细引用，删除后
     * 明细的 {@code goodsid} 即成悬空外键——历史单据的商品名称列全部渲染为空，
     * 且部门结存 {@code bus_stock} 会留下无法追溯的孤儿余额。
     * 删除供应商是低频操作，故用一条 SQL 的三个关联子查询一次性取回三类引用计数，
     * 避免多次往返。
     *
     * @param providerid 供应商ID
     * @return 包含 transferItems / stocktakingItems / requisitionItems 三个计数键的 Map
     */
    @Select("SELECT "
            + "(SELECT COUNT(*) FROM bus_transfer_item ti JOIN bus_goods g ON ti.goodsid = g.id "
            + "   WHERE g.providerid = #{providerid}) AS transferItems, "
            + "(SELECT COUNT(*) FROM bus_stocktaking_item si JOIN bus_goods g ON si.goodsid = g.id "
            + "   WHERE g.providerid = #{providerid}) AS stocktakingItems, "
            + "(SELECT COUNT(*) FROM bus_requisition_item ri JOIN bus_goods g ON ri.goodsid = g.id "
            + "   WHERE g.providerid = #{providerid}) AS requisitionItems")
    java.util.Map<String, Object> countGoodsReferencesByProviderId(@Param("providerid") Integer providerid);

    /**
     * 统计某供应商名下商品在部门结存表（bus_stock）中的非零结存行数（删除供应商前校验）。
     *
     * <p><b>为什么需要</b>：删除供应商会<b>物理 DELETE</b> 其名下商品行。原库存校验只看
     * {@code bus_goods.number}，但两套账不变量是按商品总量维护的——存在极端情况
     * {@code number=0} 而 {@code bus_stock} 中各仓位有正负互抵的非零行，
     * 商品被物理删除后这些行即成孤儿结存。与 CustomerMapper 的删除守卫对齐，
     * 物理删除前必须确认 bus_stock 中无非零结存。
     *
     * @param providerid 供应商ID
     * @return 非零结存行数
     */
    @Select("SELECT COUNT(*) FROM bus_stock s JOIN bus_goods g ON s.goods_id = g.id "
            + "WHERE g.providerid = #{providerid} AND s.number <> 0")
    long countNonZeroStockByProviderId(@Param("providerid") Integer providerid);

    /**
     * 一次性统计某商品被"业务数据"引用的次数（非零部门结存/库存流水/调拨/盘点/领料明细/出入库单据）。
     *
     * <p><b>为什么需要</b>：{@code GoodsServiceImpl#deleteGoodsById} 的级联删除是<b>物理 DELETE</b>，
     * 会销毁出入库/退库单据，且不清理 bus_stock 部门结存——直接打破
     * {@code SUM(bus_stock.number) == SUM(bus_goods.number)} 的两套账不变量，
     * 并留下孤儿结存与孤儿流水。删除商品前必须先校验这些引用全部为零。
     * 删除商品是低频操作，故用一条 SQL 的关联子查询一次性取回全部计数，避免多次往返。
     *
     * @param goodsid 商品ID
     * @return 包含 stockRows/stockFlows/transferItems/stocktakingItems/requisitionItems/documents 计数键的 Map
     */
    // v1.8.1：补回两张漏统计的引用表。原实现只统计 6 类，遗漏了
    // bus_monthly_stocktake_item（月度盘存明细）与 bus_inventory_snapshot（库存快照）——
    // 这两张表都以 goodsid 引用商品，却不在守卫计数内，于是"生成过月度盘存/快照后删商品"
    // 会直接放行：商品被物理删除而明细/快照行残留成孤儿引用（月度盘存明细还会继续出现在
    // 已确认的月末留档记录里，且无法再关联到商品）。
    @Select("SELECT "
            + "(SELECT COUNT(*) FROM bus_stock WHERE goods_id = #{goodsid} AND number <> 0) AS stockRows, "
            + "(SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id = #{goodsid}) AS stockFlows, "
            + "(SELECT COUNT(*) FROM bus_transfer_item WHERE goodsid = #{goodsid}) AS transferItems, "
            + "(SELECT COUNT(*) FROM bus_stocktaking_item WHERE goodsid = #{goodsid}) AS stocktakingItems, "
            + "(SELECT COUNT(*) FROM bus_requisition_item WHERE goodsid = #{goodsid}) AS requisitionItems, "
            + "(SELECT COUNT(*) FROM bus_monthly_stocktake_item WHERE goodsid = #{goodsid}) AS monthlyItems, "
            + "(SELECT COUNT(*) FROM bus_inventory_snapshot WHERE goodsid = #{goodsid}) AS snapshotRows, "
            + "(SELECT (SELECT COUNT(*) FROM bus_inport WHERE goodsid = #{goodsid} AND isdelete = 0) "
            + "      + (SELECT COUNT(*) FROM bus_sales WHERE goodsid = #{goodsid} AND isdelete = 0) "
            + "      + (SELECT COUNT(*) FROM bus_salesback WHERE goodsid = #{goodsid} AND isdelete = 0) "
            + "      + (SELECT COUNT(*) FROM bus_outport WHERE goodsid = #{goodsid} AND isdelete = 0)) AS documents")
    java.util.Map<String, Object> countGoodsReferencesByGoodsId(@Param("goodsid") Integer goodsid);

    /**
     * v1.8.5（QA 第三轮 F8）：统计被【逻辑删除】商品占用的同编码行数。
     *
     * <p>背景：{@code uk_productcode} 是单列唯一索引（含 {@code isdelete=1} 行），而常规查重
     * {@code isProductCodeExists} 走 {@code @TableLogic} 只看 isdelete=0 —— 已删商品会永久占用
     * 编码，重用时直接撞唯一索引，用户只见裸"添加失败/修改失败"（实测复现）。
     * 本查询绕过逻辑删过滤，专用于给出可读提示（更换编码或恢复原商品）。
     *
     * @param productcode 商品编码
     * @return 同编码的逻辑删商品行数
     */
    @Select("SELECT COUNT(*) FROM bus_goods WHERE productcode = #{productcode} AND isdelete = 1")
    int countDeletedByProductCode(@Param("productcode") String productcode);

    /**
     * 商品下拉选择：仅投影前端需要的列，并一次联表带回供应商名称（v1.7.5 性能优化）。
     *
     * <p><b>优化前</b>：Controller 走 {@code goodsService.list(仅 available 条件)} 取回 {@code Goods} 全字段，
     * 再单独批量查一次供应商名称 —— 两次数据库往返、18 列、2775 商品时响应体 <b>1.05 MB</b>。
     * <br><b>优化后</b>：一条 SQL 联表投影 9 列，一次往返，未使用字段不再出现在报文里。
     *
     * <p>沿用原查询语义：仅取上架（{@code available = 1}）且未逻辑删除的商品。
     *
     * @param available 上架状态（传 {@code Constast.AVAILABLE_TRUE}）
     * @return 下拉专用精简对象列表
     */
    @Select("SELECT g.id, g.goodsname, g.size, g.goodspackage, g.productcode, g.price, g.number, "
            + "       g.providerid, p.providername "
            + "FROM bus_goods g "
            + "LEFT JOIN bus_provider p ON p.id = g.providerid "
            + "WHERE g.available = #{available} AND g.isdelete = 0 "
            + "ORDER BY g.id")
    List<com.sunlee.bus.vo.GoodsSelectVo> selectForDropdown(@Param("available") Integer available);

    /**
     * 选货弹窗「现有库存」表：有库存的商品分页列表（v1.8.0 起改为<b>账面库存口径</b>）。
     *
     * <p><b>为什么要改口径（v1.8.0 修复 P1）</b>：本查询原先在批次账上，{@code stockNumber}
     * 取的是「Σ入库 − Σ出库」。而期初建账的库存（无入库单）在这个口径下恒为 0 ——
     * 现场 2149 个有货商品全部被 {@code HAVING stockNumber > 0} 过滤掉，
     * 出库/领料的选货弹窗**一个物料都列不出来**，用户无法通过界面开单。
     *
     * <p>现改为直接取账面库存 {@code bus_goods.number}，与出库守卫
     * （{@code adjustStock} 实际扣减的余额）严格同源，杜绝"弹窗显示有货、提交却报库存不足"。
     *
     * <p>v1.8.58：覆盖导入的「产品信息」表没有价格列，{@code bus_goods.price} 全为 NULL，
     * 导致原档案价口径的 {@code avgPrice = 0}、批量出库默认价为空、金额按 0 计。
     * 现改为有效入库单加权均价 {@code Σ(inportprice × number) / Σ(number)}，
     * 无入库单时才回落 {@code g.price}；{@code stockAmount = stockNumber × avgPrice}。
     *
     * @param keyword 名称/编码/规格模糊（可为 null）
     * @param limit   每页条数
     * @param offset  偏移
     * @return 物料行（goodsId / productcode / goodsname / size / goodspackage /
     *         stockNumber=账面库存 / stockAmount=库存金额 / avgPrice=均价）
     */
    @Select("<script>"
            + "SELECT t.*, t.stockNumber * t.avgPrice AS stockAmount FROM ("
            + "SELECT g.id AS goodsId, g.productcode AS productcode, g.goodsname AS goodsname, "
            + "g.size AS size, g.goodspackage AS goodspackage, "
            + "IFNULL(g.number,0) AS stockNumber, "
            // v1.8.58：档案价 bus_goods.price 在覆盖导入后全为 NULL，改用有效入库单的
            // 加权均价 Σ(入库价×入库量)/Σ入库量；无入库单时才回落商品档案价。
            + "COALESCE((SELECT ROUND(SUM(i.inportprice * i.number) / NULLIF(SUM(i.number),0), 6) "
            + "          FROM bus_inport i WHERE i.goodsid = g.id AND i.isdelete = 0 "
            + "            AND i.inportprice IS NOT NULL AND i.number &gt; 0), "
            + "         g.price, 0) AS avgPrice "
            + "FROM bus_goods g "
            + "WHERE g.isdelete = 0 AND g.available = 1 AND IFNULL(g.number,0) &gt; 0.0001 "
            + "<if test='keyword != null and keyword != \"\"'>"
            + "AND (g.goodsname LIKE CONCAT('%', #{keyword}, '%') "
            + "  OR g.productcode LIKE CONCAT('%', #{keyword}, '%') "
            + "  OR IFNULL(g.size,'') LIKE CONCAT('%', #{keyword}, '%')) "
            + "</if>"
            + "ORDER BY g.goodsname ASC, g.productcode ASC LIMIT #{limit} OFFSET #{offset}"
            + ") t"
            + "</script>")
    List<java.util.Map<String, Object>> selectCurrentStockForOutbound(@Param("keyword") String keyword,
                                                                     @Param("limit") int limit,
                                                                     @Param("offset") int offset);

    /**
     * 与 {@link #selectCurrentStockForOutbound} 配套的总数统计（分页用）。
     *
     * @param keyword 名称/编码/规格模糊（可为 null）
     * @return 满足条件的商品数（账面库存 &gt; 0）
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM bus_goods g "
            + "WHERE g.isdelete = 0 AND g.available = 1 AND IFNULL(g.number,0) &gt; 0.0001 "
            + "<if test='keyword != null and keyword != \"\"'>"
            + "AND (g.goodsname LIKE CONCAT('%', #{keyword}, '%') "
            + "  OR g.productcode LIKE CONCAT('%', #{keyword}, '%') "
            + "  OR IFNULL(g.size,'') LIKE CONCAT('%', #{keyword}, '%')) "
            + "</if>"
            + "</script>")
    long countCurrentStockForOutbound(@Param("keyword") String keyword);

    /**
     * v1.8.58：按商品批量计算「有效入库单加权均价」。
     *
     * <p>口径为 {@code Σ(inportprice × number) / Σ(number)}，仅统计未删除、单价非空且数量 &gt; 0
     * 的入库行（含期初建账单），结果保留 6 位小数，与 {@code bus_sales.saleprice decimal(12,6)} 对齐。
     * 用于批量出库未填价时的后端兜底，避免调用方绕过前端后落 NULL 价、报表金额记 0。
     */
    @Select("<script>"
            + "SELECT goodsid AS goodsId, "
            + "ROUND(SUM(inportprice * number) / NULLIF(SUM(number), 0), 6) AS avgPrice "
            + "FROM bus_inport "
            + "WHERE isdelete = 0 AND inportprice IS NOT NULL AND number &gt; 0 "
            + "AND goodsid IN "
            + "<foreach collection='goodsIds' item='gid' open='(' separator=',' close=')'>#{gid}</foreach> "
            + "GROUP BY goodsid"
            + "</script>")
    List<java.util.Map<String, Object>> selectWeightedAvgInportPrices(@Param("goodsIds") List<Integer> goodsIds);

    /**
     * 统计编码被占用次数（<b>含逻辑删行</b>）。
     *
     * <p>v1.8.20 OBS-03(P3)：{@code uk_productcode} 唯一索引覆盖 isdelete=1 的行，
     * 而 QueryWrapper 查询会被 @TableLogic 自动追加 isdelete=0 —— 于是
     * {@code checkProductCode} 对「已删商品占用过的编码」返回 exists=false（前端放行），
     * 真正保存时却被唯一索引拒绝（且报错不可读）。此处绕开 @TableLogic，
     * 使「预校验」与「落库约束」口径一致。
     */
    @Select("<script>SELECT COUNT(*) FROM bus_goods WHERE productcode = #{code}"
            + "<if test='excludeId != null'> AND id &lt;&gt; #{excludeId}</if>"
            + "</script>")
    long countByProductCodeIncludeDeleted(@Param("code") String code,
                                          @Param("excludeId") Integer excludeId);

    /**
     * 列出全部已占用编码（<b>含逻辑删行</b>），供 Excel 导入行级查重使用。
     *
     * <p>v1.8.20 BUG-05(P3)：导入查重原只查在用编码，撞上逻辑删行占用的编码时
     * 行级校验放行、落到数据库被唯一索引拒绝，用户只看到「写入失败」而无真因。
     */
    // 注意：本方法未用 <script> 包裹，MyBatis 不做 XML 实体解析，必须直接写 <> 而非 &lt;&gt;
    @Select("SELECT productcode FROM bus_goods "
            + "WHERE productcode IS NOT NULL AND productcode <> ''")
    List<String> listAllProductCodesIncludeDeleted();
}
