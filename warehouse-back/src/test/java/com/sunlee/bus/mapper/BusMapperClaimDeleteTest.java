package com.sunlee.bus.mapper;

import org.apache.ibatis.annotations.Delete;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 删除原子抢占（v1.8.29）的 SQL 文本回归测试。
 *
 * <p><b>锁什么</b>：{@code TransferMapper}/{@code StocktakingMapper}/{@code RequisitionMapper}
 * 的 {@code claimDelete} 必须是一条<b>带状态条件</b>的 DELETE。原实现是
 * 「getById 校验状态 → removeById」两步走，check 与 act 之间审核执行/确认出库
 * 可能提交，造成「单据已删、库存已调」的账实不符（恒等式①查不出：bus_goods
 * 总数不变，错的是部门结存 bus_stock）。
 *
 * <p><b>为什么用反射读注解而不是连库跑</b>：判定语义全在 SQL 文本里
 * （{@code AND status = 0} / {@code AND status IN (0, 2)}），连库测试反而
 * 要把「抢占失败」的场景靠并发时序构造，不稳定；而文本断言能在 CI 里
 * 稳定拦住「有人把状态条件删了」这类回改。
 *
 * <p>三张表均无 {@code @TableLogic}（无 isdelete 列），删除为物理 DELETE，
 * 因此可用 {@code DELETE ... WHERE} 判行数实现抢占，无需迁移 SQL。
 */
class BusMapperClaimDeleteTest {

    private static String deleteSql(Class<?> mapper, String method) throws NoSuchMethodException {
        Method m = mapper.getMethod(method, Integer.class);
        Delete ann = m.getAnnotation(Delete.class);
        assertNotNull(ann, method + " 必须带 @Delete 注解（原子抢占删除）");
        return ann.value()[0];
    }

    /** 归一化：压掉多余空白，便于子串断言 */
    private static String squash(String sql) {
        return sql.replaceAll("\\s+", " ");
    }

    @Test
    @DisplayName("调拨删除：DELETE 必须带 status = 0 条件（待审核才可删）")
    void transferClaimDeleteGuardsStatus() throws Exception {
        String sql = squash(deleteSql(TransferMapper.class, "claimDelete"));
        assertTrue(sql.startsWith("DELETE FROM bus_transfer"), sql);
        assertTrue(sql.contains("WHERE id = #{id}"), sql);
        assertTrue(sql.contains("AND status = 0"),
                sql + " —— 缺状态条件则抢占失效：已执行/已驳回的单也能被删，与 claimExecute 竞态 → 账实不符");
    }

    @Test
    @DisplayName("盘点删除：DELETE 必须带 status = 0 条件（草稿才可删）")
    void stocktakingClaimDeleteGuardsStatus() throws Exception {
        String sql = squash(deleteSql(StocktakingMapper.class, "claimDelete"));
        assertTrue(sql.startsWith("DELETE FROM bus_stocktaking"), sql);
        assertTrue(sql.contains("WHERE id = #{id}"), sql);
        assertTrue(sql.contains("AND status = 0"),
                sql + " —— 缺状态条件则已提交/已审核单据可被删，与 claimSubmit 竞态 → 调账凭证丢失");
    }

    @Test
    @DisplayName("领料删除：DELETE 必须带 status IN (0, 2)（待确认/已驳回才可删）")
    void requisitionClaimDeleteGuardsStatus() throws Exception {
        String sql = squash(deleteSql(RequisitionMapper.class, "claimDelete"));
        assertTrue(sql.startsWith("DELETE FROM bus_requisition"), sql);
        assertTrue(sql.contains("WHERE id = #{id}"), sql);
        assertTrue(sql.contains("AND status IN (0, 2)"),
                sql + " —— 缺状态条件则已确认出库（status=1）的申请单也能被删 → 库存已扣、凭证消失");
    }

    @Test
    @DisplayName("三处抢占语义各自独立：调拨/盘点只允许未流转单据，领料额外允许已驳回")
    void threeClaimDeletesHaveDistinctSemantics() throws Exception {
        String transfer = squash(deleteSql(TransferMapper.class, "claimDelete"));
        String stocktaking = squash(deleteSql(StocktakingMapper.class, "claimDelete"));
        String requisition = squash(deleteSql(RequisitionMapper.class, "claimDelete"));
        // 调拨与盘点同口径（仅 status=0），领料更宽（含已驳回 status=2）
        assertTrue(transfer.contains("AND status = 0"));
        assertTrue(stocktaking.contains("AND status = 0"));
        assertTrue(requisition.contains("AND status IN (0, 2)"));
        assertTrue(!requisition.contains("AND status = 0"),
                "领料的可删集合是 {0,2}，不得窄化为仅 status=0，否则已驳回单据永远删不掉");
    }

    @Test
    @DisplayName("抢占方法签名稳定：返回值 int（受影响行数），入参仅 id")
    void claimDeleteSignaturesStable() throws Exception {
        for (Class<?> mapper : new Class<?>[]{
                TransferMapper.class, StocktakingMapper.class, RequisitionMapper.class}) {
            Method m = mapper.getMethod("claimDelete", Integer.class);
            assertEquals(int.class, m.getReturnType(),
                    mapper.getSimpleName() + ".claimDelete 必须返回受影响行数供调用方判 0");
            assertEquals(1, m.getParameterCount(), mapper.getSimpleName() + ".claimDelete 入参应仅 id");
            assertEquals(Integer.class, m.getParameterTypes()[0]);
        }
    }
}
