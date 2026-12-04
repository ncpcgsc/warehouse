package com.sunlee.bus.mapper;

import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 首页统计专用只读 Mapper（v1.8.51 / DAT-01）。
 *
 * <p>把「最近操作」原先 4 条独立 {@code SELECT ... ORDER BY ... LIMIT 10}
 * + Java 合并排序，收敛为一条 UNION ALL。每个分支仍各自 LIMIT 10
 * （全局 Top10 必然落在各分支 Top10 之内，结果集等价），外层统一排序取 10。
 *
 * <p><b>口径保持</b>：
 * <ul>
 *   <li>{@code WHERE isdelete = 0} 显式补上 MyBatis-Plus {@code @TableLogic}
 *       原先自动追加的逻辑删过滤；</li>
 *   <li>不加 {@code paytype <> '期初'} 过滤 —— 原 4 条 QueryWrapper 也没有，
 *       且期初行固定为 2026-01-01，不会进入 Top10；保持行为零漂移；</li>
 *   <li>{@code opRank} 与 {@code opId} 作为并列时间的确定性次级排序键，
 *       对应原 Java 稳定排序的分支先后（进货→出库→进货退货→出库退货）；</li>
 *   <li>退供/退库使用物理时间列 {@code outputtime} / {@code salesbacktime}
 *       （实体字段 {@code outboundReturnTime} 靠 {@code @TableField("salesbacktime")}
 *       映射，裸 SQL 必须用物理列名）。</li>
 * </ul>
 */
public interface DashboardMapper {

    /**
     * 最近 10 条操作（四类单据合并）。
     * 返回列：opType / typeTag / goodsid / number / opTime / operateperson / opRank / opId。
     */
    @Select("SELECT opType, typeTag, goodsid, number, opTime, operateperson, opRank, opId FROM ("
            + " (SELECT '进货' AS opType, 'success' AS typeTag, goodsid, number,"
            + "         inporttime AS opTime, operateperson, 1 AS opRank, id AS opId"
            + "    FROM bus_inport WHERE isdelete = 0 ORDER BY inporttime DESC LIMIT 10)"
            + " UNION ALL"
            + " (SELECT '出库', 'primary', goodsid, number,"
            + "         salestime AS opTime, operateperson, 2, id"
            + "    FROM bus_sales WHERE isdelete = 0 ORDER BY salestime DESC LIMIT 10)"
            + " UNION ALL"
            + " (SELECT '进货退货', 'warning', goodsid, number,"
            + "         outputtime AS opTime, operateperson, 3, id"
            + "    FROM bus_outport WHERE isdelete = 0 ORDER BY outputtime DESC LIMIT 10)"
            + " UNION ALL"
            + " (SELECT '出库退货', 'danger', goodsid, number,"
            + "         salesbacktime AS opTime, operateperson, 4, id"
            + "    FROM bus_salesback WHERE isdelete = 0 ORDER BY salesbacktime DESC LIMIT 10)"
            + ") t ORDER BY opTime DESC, opRank ASC, opId ASC LIMIT 10")
    List<Map<String, Object>> listRecentOperations();
}
