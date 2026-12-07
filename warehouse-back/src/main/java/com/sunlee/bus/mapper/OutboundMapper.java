package com.sunlee.bus.mapper;

import com.sunlee.bus.entity.Outbound;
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
 * @since 2026-04-20
 */
public interface OutboundMapper extends BaseMapper<Outbound> {

    /** v1.8.72 / P1-5：恢复指定前缀+分钟下已有最大单据号，供重启后续号。 */
    @Select("SELECT id FROM bus_sales WHERE id LIKE CONCAT(#{prefix}, '%') "
            + "ORDER BY CHAR_LENGTH(id) DESC, id DESC LIMIT 1")
    String maxIdByPrefix(@Param("prefix") String prefix);

    /**
     * 行级排他锁查询出库单（{@code SELECT ... FOR UPDATE}，表 {@code bus_sales}）。
     *
     * <p>用于「部门退库回仓」额度校验的并发一致性：先锁住该出库单行，后续在<b>同一事务</b>内
     * 重算已退库数量，两个并发退库请求串行化——后到者等先到者提交后才读到最新已退数，
     * 杜绝 check-then-act 竞态导致的超额退库（TOCTOU）。
     * 注意：必须在事务内调用（{@code OutboundReturnServiceImpl} 类级 {@code @Transactional}）。
     *
     * @param id 出库单ID
     * @return 出库单（不存在返回 null）
     */
    @Select("SELECT * FROM bus_sales WHERE id = #{id} FOR UPDATE")
    Outbound selectByIdForUpdate(@Param("id") String id);

    List<Map<String, Object>> querySalesAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate);

    List<Map<String, Object>> querySalesGoodsAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate, @Param("limit") Integer limit);

    List<Map<String, Object>> querySalesRevenueAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate);

    /**
     * 按部门汇总出库金额和数量（含年度/月度维度）
     */
    List<Map<String, Object>> queryDeptSalesSummary(@Param("startDate") String startDate, @Param("endDate") String endDate,
                                                    @Param("year") String year, @Param("month") String month);

    /**
     * 按年度月份汇总出库金额
     */
    List<Map<String, Object>> queryMonthlySalesSummary(@Param("year") String year);

    // v1.8.35（复查 L3）：删除 queryMonthlySalesQty —— 无调用方死代码（对应 XML 一并删除）。

    // ==================== v1.8.33 按月份导入（导入前清空该月份） ====================

    /**
     * 查出指定月份下<b>未删除</b>的出库单（表 {@code bus_sales}，{@code isdelete = 0}）。
     *
     * <p>用于「按月份导入」前的清空：调用方据此计算净额冲销量（<b>按 deptid 分组回加</b>，
     * 见 v1.8.31 C-01）并级联软删退库单。
     *
     * @param months 月份集合（{@code yyyyMM}）；空集合返回空列表
     */
    List<Outbound> selectActiveByMonths(@Param("months") java.util.Collection<String> months);

    /**
     * 按月份<b>原子软删</b>出库单（{@code UPDATE bus_sales SET isdelete=1 WHERE isdelete=0 AND month IN (...)}）。
     *
     * <p>返回受影响行数，作为<b>并发清空守卫</b>。
     */
    int logicDeleteByMonths(@Param("months") java.util.Collection<String> months);

}
