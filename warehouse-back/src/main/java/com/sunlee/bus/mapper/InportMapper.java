package com.sunlee.bus.mapper;

import com.sunlee.bus.entity.Inport;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`); (`goo Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-04-01
 */
public interface InportMapper extends BaseMapper<Inport> {

    /** v1.8.72 / P1-5：恢复指定前缀+分钟下已有最大单据号，供重启后续号。 */
    @Select("SELECT id FROM bus_inport WHERE id LIKE CONCAT(#{prefix}, '%') "
            + "ORDER BY CHAR_LENGTH(id) DESC, id DESC LIMIT 1")
    String maxIdByPrefix(@Param("prefix") String prefix);

    /**
     * 行级排他锁查询进货单（{@code SELECT ... FOR UPDATE}）。
     *
     * <p>用于「进货退货额度校验」的并发一致性：先锁住该进货单行，后续在<b>同一事务</b>内
     * 重算已退货数量，两个并发退货请求会串行化——后到者等待先到者提交后才读到最新已退数，
     * 杜绝 check-then-act 竞态导致的超额退货（TOCTOU）。
     * 注意：必须在事务内调用（{@code OutportServiceImpl} 类级 {@code @Transactional}），
     * 锁随事务提交/回滚自动释放。
     *
     * @param id 进货单ID
     * @return 进货单（不存在返回 null）
     */
    @Select("SELECT * FROM bus_inport WHERE id = #{id} FOR UPDATE")
    Inport selectByIdForUpdate(@Param("id") String id);

    List<Map<String, Object>> queryInportAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate);

    List<Map<String, Object>> queryInportGoodsAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate, @Param("limit") Integer limit);

    List<Map<String, Object>> queryInportCostAnalysis(@Param("type") String type, @Param("startDate") String startDate, @Param("endDate") String endDate);

    /**
     * 按供应商汇总采购金额和数量（含年度/月度维度）
     */
    List<Map<String, Object>> queryProviderPurchaseSummary(@Param("startDate") String startDate, @Param("endDate") String endDate,
                                                           @Param("year") String year, @Param("month") String month);

    /**
     * 按年度月份汇总采购金额（v1.5.9: 不含期初单据 paytype='期初'，期初单独成行）
     */
    List<Map<String, Object>> queryMonthlyPurchaseSummary(@Param("year") String year);

    /**
     * v1.5.9: 期初单据金额合计（paytype='期初'，用于月度汇总期初行）
     */
    BigDecimal queryOpeningAmount(@Param("year") String year);

    // v1.8.35（复查 L3）：删除 queryMonthlyInportQty —— v1.5.9 月度汇总改为
    // 金额滚动口径后已无调用方，属死代码（对应 XML 一并删除）。

    // ==================== v1.8.33 按月份导入（导入前清空该月份） ====================

    /**
     * 查出指定月份下<b>未删除</b>的入库单（{@code isdelete = 0}）。
     *
     * <p>用于「按月份导入」前的清空：调用方据此计算净额冲销量并级联软删退货单。
     * 只取主键 / 商品 / 数量三列，避免把 remark 等大字段拉进内存。
     *
     * @param months 月份集合（{@code yyyyMM}）；空集合返回空列表
     */
    List<Inport> selectActiveByMonths(@Param("months") java.util.Collection<String> months);

    /**
     * 按月份<b>原子软删</b>入库单（{@code UPDATE ... SET isdelete=1 WHERE isdelete=0 AND month IN (...)}）。
     *
     * <p>返回受影响行数，作为<b>并发清空守卫</b>：并发的两次导入清空同一月份时，
     * 后到者在该月份上只可能更新到 0 行，从而不会把库存重复冲销。
     */
    int logicDeleteByMonths(@Param("months") java.util.Collection<String> months);

}
