package com.sunlee.bus.mapper;

import java.math.BigDecimal;

import com.sunlee.bus.entity.Outport;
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
 * @since 2026-04-10
 */
public interface OutportMapper extends BaseMapper<Outport> {

    /**
     * 统计某进货单已退货总数（仅未删除的退货单）
     */
    @Select("SELECT IFNULL(SUM(number), 0) FROM bus_outport WHERE inportid = #{inportid} AND isdelete = 0")
    BigDecimal sumReturnedByInportId(@Param("inportid") String inportid);

    // ==================== v1.8.33 按月份导入（批量清空配套） ====================

    /**
     * 按入库单 ID 集合<b>分组</b>统计已退货数量（仅未删除退货单）。
     *
     * <p>单条版本 {@link #sumReturnedByInportId} 在批量清空场景下会产生 N 次往返
     * （某月份可达数千行），此处改为一次 {@code GROUP BY} 取回。
     *
     * @return 每行 {@code {inportid, returned}}；无数据时返回空列表
     */
    List<Map<String, Object>> sumReturnedByInportIds(@Param("ids") java.util.Collection<String> ids);

    /**
     * 按入库单 ID 集合<b>原子软删</b>退货单（级联删除配套，并发守卫）。
     */
    int logicDeleteByInportIds(@Param("ids") java.util.Collection<String> ids);

    // v1.8.35（复查 L3）：删除 queryMonthlyOutportQty —— 无调用方死代码（对应 XML 一并删除）。

    /**
     * v1.5.9: 按年度月份汇总退货金额（退回供应商，库存金额 −）。
     * v1.8.36（复查 L8）：增加 {@code year} 参数，与入库/出库月度口径对齐；
     * 指定年份时按 sargable 开闭区间过滤，消除跨年月份混入滚动累计的缺陷。
     */
    @Select("<script>"
            + "SELECT DATE_FORMAT(outputtime, '%Y-%m') AS ym, IFNULL(SUM(outportprice * number), 0) AS totalAmount "
            + "FROM bus_outport WHERE isdelete = 0 "
            + "<if test=\"year != null and year != ''\">"
            + "AND outputtime &gt;= STR_TO_DATE(CONCAT(#{year}, '-01-01'), '%Y-%m-%d') "
            + "AND outputtime &lt; DATE_ADD(STR_TO_DATE(CONCAT(#{year}, '-01-01'), '%Y-%m-%d'), INTERVAL 1 YEAR) "
            + "</if>"
            + "GROUP BY DATE_FORMAT(outputtime, '%Y-%m')"
            + "</script>")
    List<Map<String, Object>> queryMonthlyOutportAmount(@Param("year") String year);
}
