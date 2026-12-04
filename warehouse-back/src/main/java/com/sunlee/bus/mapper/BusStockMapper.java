package com.sunlee.bus.mapper;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.BusStock;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 部门结存库存 Mapper（{@code bus_stock}）。
 *
 * <p>除 MyBatis-Plus 通用 CRUD 外，仅暴露两个「原子移库」型 SQL：
 * <ul>
 *   <li>{@link #moveOut}：扣减调出方，带 {@code number >= #{number}} 守卫，库存不足返回 0 行；</li>
 *   <li>{@link #moveIn}：增加调入方，{@code INSERT ... ON DUPLICATE KEY UPDATE} 幂等累加。</li>
 * </ul>
 * 两者在同事务内顺序执行即为一次「真实库存调拨」，零和且并发安全。
 *
 * @see com.sunlee.bus.entity.BusStock
 */
public interface BusStockMapper extends BaseMapper<BusStock> {

    /**
     * 原子扣减某部门某商品的结存：{@code number = number - #{number}}，
     * 且仅当 {@code number >= #{number}}。返回受影响行数（0 表示余额不足或部门无此商品）。
     */
    @Update("UPDATE bus_stock SET number = number - #{number} " +
            "WHERE goods_id = #{goodsId} AND customer_id = #{customerId} AND number >= #{number}")
    int moveOut(@Param("goodsId") Integer goodsId,
                @Param("customerId") Integer customerId,
                @Param("number") BigDecimal number);

    /**
     * 原子增加某部门某商品的结存：不存在则插入、存在则累加（幂等）。
     * 返回受影响行数（插入=1，累加=2，MariaDB 语义）。
     */
    @Update("INSERT INTO bus_stock (goods_id, customer_id, number) VALUES (#{goodsId}, #{customerId}, #{number}) " +
            "ON DUPLICATE KEY UPDATE number = number + #{number}")
    int moveIn(@Param("goodsId") Integer goodsId,
               @Param("customerId") Integer customerId,
               @Param("number") BigDecimal number);

    /**
     * 列出持有某商品且余额为正的部门，按余额从大到小排序。
     *
     * <p><b>用途</b>：出库/退货出库是"公司层面"的减量，而 {@code bus_stock} 只知道货在谁手里。
     * 当中心仓余额不足以扣减时，需要按持有量从大到小级联扣减其它部门，
     * 避免"公司明明有货、却因为货在部门手里而拒绝出库"。
     *
     * <p>只返回 {@code number > 0} 的行：余额为 0 的部门无可扣减，纳入只会增加空转。
     *
     * @param goodsId 商品ID
     * @return 每行含 {@code customerId} 与 {@code number}（按 number 倒序）
     */
    @Select("SELECT customer_id AS customerId, number FROM bus_stock "
            + "WHERE goods_id = #{goodsId} AND number > 0 ORDER BY number DESC")
    List<java.util.Map<String, Object>> listPositiveHolders(@Param("goodsId") Integer goodsId);

    /**
     * 统计结存表是否已灌数（用于部署时幂等初始化判断）。
     */
    @Select("SELECT COUNT(*) FROM bus_stock")
    int countAny();

    /**
     * 查询某部门全部结存（含数量为 0 的行），用于后续前端展示/核对。
     */
    @Select("SELECT * FROM bus_stock WHERE customer_id = #{customerId}")
    List<BusStock> listByCustomer(@Param("customerId") Integer customerId);

    /**
     * 查询某部门某商品的结存余额；无对应行返回 {@code null}（避免拆箱 NPE）。
     *
     * <p>用于：① 调拨建单时把调出部门余额快照到 {@code TransferItem.bookstock}；
     * ② 调拨执行时计算「期间库存变动」{@code periodDelta = 实时余额 − 建单快照}。
     *
     * @param goodsId    商品ID（bus_goods.id）
     * @param customerId 部门ID（bus_customer.id，总库=999999）
     * @return 结存数量，或 {@code null}（该部门从未持有该商品）
     */
    @Select("SELECT number FROM bus_stock WHERE goods_id = #{goodsId} AND customer_id = #{customerId}")
    BigDecimal getBalance(@Param("goodsId") Integer goodsId, @Param("customerId") Integer customerId);

    /**
     * 批量查询同一部门下多个商品的结存余额（一次 IN 查询）。
     *
     * <p>存在的意义：调拨执行 {@code executeTransfer} 需要逐明细算
     * {@code periodDelta = 实时余额 − bookstock}。原实现在循环内逐件调
     * {@link #getBalance}，一张 N 条明细的调拨单就是 N 次 SELECT（且都落在同一事务内持锁期间）。
     * 改为执行前一次性批量预查，N 次往返降为 1 次。
     *
     * <p><b>语义等价性</b>：调用点必须保证预查发生在任何 moveOut/moveIn 之前，
     * 此时余额即"执行前实时余额"，与循环内逐件读取的结果完全一致。
     *
     * @param goodsIds   商品ID集合（为空时返回空 List，不拼 IN () 空语句）
     * @param customerId 部门ID（总库=999999）
     * @return 结存行集合（只含 goods_id 与 number，未持有该商品的 ID 不会出现）
     */
    @Select("<script>"
            + "SELECT goods_id AS goodsId, number FROM bus_stock "
            + "WHERE customer_id = #{customerId} "
            + "<choose>"
            + "  <when test='goodsIds != null and goodsIds.size() &gt; 0'>"
            + "    AND goods_id IN "
            + "    <foreach collection='goodsIds' item='g' open='(' separator=',' close=')'>#{g}</foreach>"
            + "  </when>"
            // 空集合时必须短路为"查不到"，否则退化成"该部门全部结存"，反而放大数据量
            + "  <otherwise>AND 1 = 0</otherwise>"
            + "</choose>"
            + "</script>")
    List<java.util.Map<String, Object>> listBalances(@Param("goodsIds") java.util.Collection<Integer> goodsIds,
                                                     @Param("customerId") Integer customerId);
}
