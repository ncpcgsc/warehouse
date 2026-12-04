package com.sunlee.bus.mapper;

import java.math.BigDecimal;

import com.sunlee.bus.entity.OutboundReturn;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * InnoDB free: 9216 kB Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-05-01
 */
public interface OutboundReturnMapper extends BaseMapper<OutboundReturn> {

    /**
     * 统计某出库单已退库总数（仅未删除的退库单）
     */
    @Select("SELECT IFNULL(SUM(number), 0) FROM bus_salesback WHERE salesid = #{salesid} AND isdelete = 0")
    BigDecimal sumReturnedBySalesId(@Param("salesid") String salesid);

    // ==================== v1.8.33 按月份导入（批量清空配套） ====================

    /**
     * 按出库单 ID 集合<b>分组</b>统计已退库数量（仅未删除退库单，表 {@code bus_salesback}）。
     *
     * <p>单条版本 {@link #sumReturnedBySalesId} 在批量清空场景下会产生 N 次往返，此处改为一次 {@code GROUP BY}。
     *
     * @return 每行 {@code {salesid, returned}}；无数据时返回空列表
     */
    List<Map<String, Object>> sumReturnedBySalesIds(@Param("ids") java.util.Collection<String> ids);

    /**
     * 按出库单 ID 集合<b>原子软删</b>退库单（级联删除配套，并发守卫）。
     */
    int logicDeleteBySalesIds(@Param("ids") java.util.Collection<String> ids);

    /**
     * 按年度月份、商品汇总退库（部门退回库房）数量（用于期末库存价值核算）
     */
    List<Map<String, Object>> queryMonthlyOutboundReturnQty();

    /**
     * v1.5.9: 按年度月份汇总退库金额（部门退回库房，库存金额 +）。
     * v1.8.36（复查 L8）：增加 {@code year} 参数，与入库/出库月度口径对齐；
     * 指定年份时按 sargable 开闭区间过滤，消除跨年月份混入滚动累计的缺陷。
     */
    @Select("<script>"
            + "SELECT DATE_FORMAT(salesbacktime, '%Y-%m') AS ym, IFNULL(SUM(salebackprice * number), 0) AS totalAmount "
            + "FROM bus_salesback WHERE isdelete = 0 "
            + "<if test=\"year != null and year != ''\">"
            + "AND salesbacktime &gt;= STR_TO_DATE(CONCAT(#{year}, '-01-01'), '%Y-%m-%d') "
            + "AND salesbacktime &lt; DATE_ADD(STR_TO_DATE(CONCAT(#{year}, '-01-01'), '%Y-%m-%d'), INTERVAL 1 YEAR) "
            + "</if>"
            + "GROUP BY DATE_FORMAT(salesbacktime, '%Y-%m')"
            + "</script>")
    List<Map<String, Object>> queryMonthlyReturnAmount(@Param("year") String year);
}
