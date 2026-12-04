package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.StockFlow;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 库存变动流水账 Mapper（{@code bus_stock_flow}）。
 *
 * <p>除 MyBatis-Plus 通用 CRUD 外，核心是 {@link #sumPeriodChange} ——
 * 按商品批量聚合<b>某个时间窗内的净变动量</b>，这是"盘点期间库存变动冲销"的算法基础。
 *
 * <p><b>为什么必须批量</b>：一张盘点单会快照全部商品（现场 27 项，更大规模可达数千项）。
 * 若在审核循环里逐商品查一次流水，就是 N 次往返且全程持有盘点单行锁。
 * 一次 {@code GROUP BY} 聚合把 N 次降为 1 次，同时也是唯一能让"同一时刻的账本快照"
 * 保持自洽的读法（逐条查的时间点不同，窗口边界会漂移）。
 *
 * @see com.sunlee.bus.enums.StockChangeTypeEnum 期间变动的排除规则
 * @author sunlee
 */
public interface StockFlowMapper extends BaseMapper<StockFlow> {

    /**
     * 批量聚合「时间窗内各商品的净变动量」。
     *
     * <p>窗口语义为<b>左开右闭</b> {@code (fromTime, toTime]}：
     * <ul>
     *   <li>左开：DATETIME 为秒级精度，无法区分同一秒内"快照前"与"快照后"的先后。
     *       左闭会在"建单同秒、快照之前"提交的变动上重复补偿（其量已含在 booknumber
     *       快照里又计入窗口，v1.7.3 回归实测多扣 100）；左开则漏掉"建单同秒、快照之后"
     *       的变动。两害相权，本查询保留左开（历史行为）；<b>新单据的同秒歧义由
     *       {@link #sumPeriodChangeByIdRange} 的流水 ID 水位机制精确消除</b>，
     *       本时间窗仅作为无水位历史单据的回退路径；</li>
     *   <li>右闭：{@code toTime} 是实盘数冻结（提交）时刻，这一瞬间的变动仍属"盘点期间"。</li>
     * </ul>
     *
     * @param goodsIds     待聚合的商品ID集合；为空时短路为 {@code 1=0}（返回空结果），
     *                     避免退化成"聚合全表"
     * @param fromExclusive 窗口左端（不含）
     * @param toTime       窗口右端（含）
     * @param excludeTypes 需要排除的变动类型码集合（盘点自身调账），传空则不过滤
     * @return 每行含 {@code goodsId} 与 {@code netChange}（无变动的商品不会出现在结果里）
     */
    @Select("<script>"
            + "SELECT goods_id AS goodsId, COALESCE(SUM(change_number), 0) AS netChange "
            + "FROM bus_stock_flow "
            + "WHERE operatetime &gt; #{fromExclusive} "
            + "  AND operatetime &lt;= #{toTime} "
            + "<choose>"
            + "  <when test='goodsIds != null and goodsIds.size() &gt; 0'>"
            + "    AND goods_id IN "
            + "    <foreach collection='goodsIds' item='g' open='(' separator=',' close=')'>#{g}</foreach>"
            + "  </when>"
            // 空集合必须短路，否则 GROUP BY 会退化成全表聚合
            + "  <otherwise>AND 1 = 0</otherwise>"
            + "</choose>"
            + "<choose>"
            + "  <when test='excludeTypes != null and excludeTypes.size() &gt; 0'>"
            + "    AND change_type NOT IN "
            + "    <foreach collection='excludeTypes' item='t' open='(' separator=',' close=')'>#{t}</foreach>"
            + "  </when>"
            + "  <otherwise>AND 1 = 1</otherwise>"
            + "</choose>"
            + "GROUP BY goods_id"
            + "</script>")
    List<Map<String, Object>> sumPeriodChange(@Param("goodsIds") Collection<Integer> goodsIds,
                                              @Param("fromExclusive") Date fromExclusive,
                                              @Param("toTime") Date toTime,
                                              @Param("excludeTypes") Collection<String> excludeTypes);

    /**
     * 批量聚合「流水 ID 区间内各商品的净变动量」（v1.7.3 水位机制）。
     *
     * <p><b>为什么改用 ID 区间</b>：bus_stock_flow 的 operatetime 是秒级 DATETIME，
     * 无法区分同一秒内"快照前 / 快照后"的先后——时间窗无论左开左闭都有约 1 秒的歧义窗口。
     * 而流水主键 id 由 InnoDB 自增分配、与提交先后一致，用它做窗口边界是<b>精确</b>的：
     * <ul>
     *   <li>左界 {@code fromIdExclusive}：建单时快照查询之前打的水位
     *       （MAX(id)），id 更大的流水必然不在 booknumber 快照里；</li>
     *   <li>右界 {@code toIdInclusive}：提交（实盘冻结）时打的水位，id 更小的
     *       变动都发生在实盘数确定之前，理应补偿。</li>
     * </ul>
     *
     * @param goodsIds       待聚合的商品ID集合；为空时短路为 {@code 1=0}
     * @param fromIdExclusive 左界（不含）
     * @param toIdInclusive  右界（含）
     * @param excludeTypes   排除的变动类型码集合（盘点自身调账），传空则不过滤
     * @return 每行含 {@code goodsId} 与 {@code netChange}
     */
    @Select("<script>"
            + "SELECT goods_id AS goodsId, COALESCE(SUM(change_number), 0) AS netChange "
            + "FROM bus_stock_flow "
            + "WHERE id &gt; #{fromIdExclusive} "
            + "  AND id &lt;= #{toIdInclusive} "
            + "<choose>"
            + "  <when test='goodsIds != null and goodsIds.size() &gt; 0'>"
            + "    AND goods_id IN "
            + "    <foreach collection='goodsIds' item='g' open='(' separator=',' close=')'>#{g}</foreach>"
            + "  </when>"
            + "  <otherwise>AND 1 = 0</otherwise>"
            + "</choose>"
            + "<choose>"
            + "  <when test='excludeTypes != null and excludeTypes.size() &gt; 0'>"
            + "    AND change_type NOT IN "
            + "    <foreach collection='excludeTypes' item='t' open='(' separator=',' close=')'>#{t}</foreach>"
            + "  </when>"
            + "  <otherwise>AND 1 = 1</otherwise>"
            + "</choose>"
            + "GROUP BY goods_id"
            + "</script>")
    List<Map<String, Object>> sumPeriodChangeByIdRange(@Param("goodsIds") Collection<Integer> goodsIds,
                                                       @Param("fromIdExclusive") long fromIdExclusive,
                                                       @Param("toIdInclusive") long toIdInclusive,
                                                       @Param("excludeTypes") Collection<String> excludeTypes);

    /**
     * 当前流水表最大 ID（水位）。建单快照前、提交时各打一次，
     * 作为「盘点期间变动」窗口的精确左右边界。
     *
     * @return MAX(id)，空表返回 0
     */
    @Select("SELECT COALESCE(MAX(id), 0) FROM bus_stock_flow")
    long selectMaxFlowId();

    /**
     * 汇总某商品的<b>全部</b>流水净额，用于账实核对：
     * {@code 初始余额 + 本值 == 当前 bus_goods.number} 应当成立。
     *
     * @param goodsId 商品ID
     * @return 全部流水的净变动合计（无流水返回 0）
     */
    @Select("SELECT COALESCE(SUM(change_number), 0) FROM bus_stock_flow WHERE goods_id = #{goodsId}")
    long sumAllChanges(@Param("goodsId") Integer goodsId);

    /**
     * 查询某商品最近若干条流水（按时间倒序），用于人工追溯余额异常。
     *
     * @param goodsId 商品ID
     * @param limit   返回条数上限
     */
    @Select("SELECT * FROM bus_stock_flow WHERE goods_id = #{goodsId} "
            + "ORDER BY operatetime DESC, id DESC LIMIT #{limit}")
    List<StockFlow> listRecentByGoods(@Param("goodsId") Integer goodsId,
                                      @Param("limit") int limit);
}
