package com.sunlee.bus.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 报表 / 万能查询 Mapper
 *
 * <p><b>2026-09-06 日期条件改写（性能）</b>：原先日期区间条件写作
 * {@code AND DATE(i.inporttime) >= #{startTime}}。把索引列包在函数里会使
 * {@code bus_inport.inporttime} / {@code bus_sales.salestime} 上的索引<b>完全失效</b>，
 * 每张流水表都退化为全表扫描；万能查询一次请求要跑「条数统计 × 2 + 分页数据 × 2」共 4 条这样的 SQL，
 * 数据量增长后延迟线性上升。现改为可走索引的范围条件（sargable）：
 * {@code col >= STR_TO_DATE(start, '%Y-%m-%d')} 与
 * {@code col < DATE_ADD(STR_TO_DATE(end, '%Y-%m-%d'), INTERVAL 1 DAY)}，
 * 与 {@code InportMapper.xml} 中既有写法保持一致。语义等价：原 {@code DATE(col) <= end}
 * 表示"含 end 当天"，改写后为"小于 end 次日零点"，结果集完全相同（col 为 NULL 时两者同样不匹配）。
 */
public interface ReportMapper {

    /**
     * 统一查询入库与出库流水（UNION ALL）。
     * 支持过滤：商品(goodsid)、供应商(providerid,仅入库)、部门(customerid,仅出库)、日期区间、类型(type: in/out/all/null)。
     *
     * <p><b>v1.8.60 / PERF-03 排序下推</b>：原实现把两个分支<b>全量</b>拼成派生表，再对
     * {@code DATE_FORMAT(...)} 产生的<b>字符串</b>做 {@code ORDER BY ... LIMIT offset,limit} ——
     * 派生表没有索引，必然 filesort，且每次翻页都要把两个分支全部物化一遍（深翻页时成本线性上升）。
     * 现改为：
     * <ol>
     *   <li>每个分支各自 {@code ORDER BY 时间列 DESC LIMIT #{fetch}}（fetch = offset + limit），
     *       使 {@code idx_inporttime} / {@code idx_salestime} 能按索引有序扫描并提前截断；</li>
     *   <li>外层只对最多 {@code 2 × fetch} 行做归并排序，且排序键改为<b>原始 DATETIME</b>
     *       （原先比较 19 位字符串）；</li>
     *   <li>按 type 用 {@code <if>} 决定是否拼入某个分支 —— 原先靠
     *       {@code AND (#{type} IS NULL OR ...)} 让优化器仍去扫描被排除的表。</li>
     * </ol>
     * 语义等价性：全局 Top(offset+limit) 必然落在各分支 Top(offset+limit) 之内，
     * 因此「分支截断 + 外层归并」与「全量物化 + 外层排序」结果集完全一致。
     *
     * <p><b>v1.8.60 确定性次级排序键（顺带修掉一个真实缺陷）</b>：现场
     * {@code bus_inport.inporttime} / {@code bus_sales.salestime} 存的是<b>当日零点</b>
     * （实测取值形如 {@code 2026-10-11 00:00:00}），同一天的单据时间戳<b>完全并列</b>。
     * 旧实现只按时间排序，并列行的先后由执行计划决定 —— 实测同一请求两次执行、翻到第二页
     * 都会拿到不同的行组合（第一页出现过的行在第二页重复出现，另一些行永远翻不到）。
     * 现追加 {@code 单据号 DESC + 类型} 作为次级键，使排序成为<b>全序</b>，分页稳定可复现；
     * 单据号本身带业务时间戳前缀（如 {@code RK20261011215723002}），DESC 即「后开的单在前」。
     *
     * <p>日期条件沿用 2026-09-06 的 sargable 改写（不把索引列包在函数里）。
     */
    @Select({
        "<script>",
        "SELECT t.type AS type, t.billId AS billId,",
        "       DATE_FORMAT(t.billTimeRaw, '%Y-%m-%d %H:%i:%s') AS billTime,",
        "       t.goodsName AS goodsName, t.partyName AS partyName,",
        "       t.number AS number, t.amount AS amount, t.operatePerson AS operatePerson",
        "FROM (",
        "  <if test='includeIn'>",
        "  (SELECT '入库' AS type, i.id AS billId, i.inporttime AS billTimeRaw, g.goodsname AS goodsName,",
        "          p.providername AS partyName, i.number AS number,",
        "          IFNULL(i.inportprice * i.number, 0) AS amount, i.operateperson AS operatePerson",
        "   FROM bus_inport i",
        "   LEFT JOIN bus_goods g ON i.goodsid = g.id",
        "   LEFT JOIN bus_provider p ON i.providerid = p.id",
        "   WHERE i.isdelete = 0",
        "    <if test='goodsid != null'> AND i.goodsid = #{goodsid} </if>",
        "    <if test='providerid != null'> AND i.providerid = #{providerid} </if>",
        "    <if test='startTime != null and startTime != \"\"'> AND i.inporttime &gt;= STR_TO_DATE(#{startTime}, '%Y-%m-%d') </if>",
        "    <if test='endTime != null and endTime != \"\"'> AND i.inporttime &lt; DATE_ADD(STR_TO_DATE(#{endTime}, '%Y-%m-%d'), INTERVAL 1 DAY) </if>",
        "   ORDER BY i.inporttime DESC, i.id DESC",
        "   LIMIT #{fetch})",
        "  </if>",
        "  <if test='includeIn and includeOut'> UNION ALL </if>",
        "  <if test='includeOut'>",
        "  (SELECT '出库' AS type, s.id AS billId, s.salestime AS billTimeRaw, g.goodsname AS goodsName,",
        "          c.customername AS partyName, s.number AS number,",
        "          IFNULL(s.saleprice * s.number, 0) AS amount, s.operateperson AS operatePerson",
        "   FROM bus_sales s",
        "   LEFT JOIN bus_goods g ON s.goodsid = g.id",
        "   LEFT JOIN bus_customer c ON s.customerid = c.id",
        "   WHERE s.isdelete = 0",
        "    <if test='goodsid != null'> AND s.goodsid = #{goodsid} </if>",
        "    <if test='customerid != null'> AND s.customerid = #{customerid} </if>",
        "    <if test='startTime != null and startTime != \"\"'> AND s.salestime &gt;= STR_TO_DATE(#{startTime}, '%Y-%m-%d') </if>",
        "    <if test='endTime != null and endTime != \"\"'> AND s.salestime &lt; DATE_ADD(STR_TO_DATE(#{endTime}, '%Y-%m-%d'), INTERVAL 1 DAY) </if>",
        "   ORDER BY s.salestime DESC, s.id DESC",
        "   LIMIT #{fetch})",
        "  </if>",
        ") t",
        "ORDER BY t.billTimeRaw DESC, t.billId DESC, t.type ASC",
        "LIMIT #{offset}, #{limit}",
        "</script>"
    })
    List<Map<String, Object>> queryUnifiedTransactions(@Param("goodsid") Integer goodsid,
                                                       @Param("providerid") Integer providerid,
                                                       @Param("customerid") Integer customerid,
                                                       @Param("startTime") String startTime,
                                                       @Param("endTime") String endTime,
                                                       @Param("includeIn") boolean includeIn,
                                                       @Param("includeOut") boolean includeOut,
                                                       @Param("offset") Integer offset,
                                                       @Param("limit") Integer limit,
                                                       @Param("fetch") Integer fetch);

    /** 万能查询 - 入库条数 */
    @Select({"<script>",
        "SELECT COUNT(*) FROM bus_inport i WHERE i.isdelete = 0",
        "  <if test='goodsid != null'> AND i.goodsid = #{goodsid} </if>",
        "  <if test='providerid != null'> AND i.providerid = #{providerid} </if>",
        "  <if test='startTime != null and startTime != \"\"'> AND i.inporttime &gt;= STR_TO_DATE(#{startTime}, '%Y-%m-%d') </if>",
        "  <if test='endTime != null and endTime != \"\"'> AND i.inporttime &lt; DATE_ADD(STR_TO_DATE(#{endTime}, '%Y-%m-%d'), INTERVAL 1 DAY) </if>",
        "</script>"
    })
    Long countInportUnified(@Param("goodsid") Integer goodsid,
                            @Param("providerid") Integer providerid,
                            @Param("startTime") String startTime,
                            @Param("endTime") String endTime);

    /** 万能查询 - 出库条数 */
    @Select({"<script>",
        "SELECT COUNT(*) FROM bus_sales s WHERE s.isdelete = 0",
        "  <if test='goodsid != null'> AND s.goodsid = #{goodsid} </if>",
        "  <if test='customerid != null'> AND s.customerid = #{customerid} </if>",
        "  <if test='startTime != null and startTime != \"\"'> AND s.salestime &gt;= STR_TO_DATE(#{startTime}, '%Y-%m-%d') </if>",
        "  <if test='endTime != null and endTime != \"\"'> AND s.salestime &lt; DATE_ADD(STR_TO_DATE(#{endTime}, '%Y-%m-%d'), INTERVAL 1 DAY) </if>",
        "</script>"
    })
    Long countSalesUnified(@Param("goodsid") Integer goodsid,
                            @Param("customerid") Integer customerid,
                            @Param("startTime") String startTime,
                            @Param("endTime") String endTime);
}
