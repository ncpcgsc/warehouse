package com.sunlee.sys.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.74 / P2-1：PurgeQuerySupport 动态 SQL 白名单化。
 *
 * <p>{@code countWhere(table, whereClause)} 把两个字符串直接拼进 SQL。
 * 当前 9 处调用均为内部硬编码常量，无外部输入路径；但方法本身是包内可达的，
 * 未来若有人把页面参数透传进来就会形成注入面。现增加白名单校验：
 * 表名与 WHERE 条件必须都在已知集合内，否则拒绝执行。
 *
 * <p><b>防恒真（红线 73/75）</b>：先证明合法组合全部通过（正向），
 * 再证明注入样本被拒（负向），避免只测一边造成的假通过。
 *
 * @author sunlee
 */
@DisplayName("v1.8.74 门禁：清空数据动态 SQL 白名单")
class PurgeQueryWhitelistV1874Test {

    @Test
    @DisplayName("T-01 ★ 现有 9 种合法组合全部放行（正向，防恒真）")
    void allKnownCombinationsAllowed() {
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_inport", "isdelete=0 AND goodsid IS NOT NULL"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_sales", "isdelete=0 AND goodsid IS NOT NULL"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_stock", "1=1"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_inport", "isdelete=0 AND providerid IS NOT NULL"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_goods", "isdelete=0 AND providerid IS NOT NULL"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_sales", "isdelete=0 AND (customerid IS NOT NULL OR deptid IS NOT NULL)"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_stock", "customer_id IS NOT NULL"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_goods", "isdelete=0 AND number <> 0"));
        // countTargetRows 用的简单条件
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_goods", "isdelete=0"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_inport", "isdelete=0"));
        assertTrue(PurgeQuerySupport.isAllowedWhere("bus_sales", "isdelete=0"));
    }

    @Test
    @DisplayName("T-02 ★ 注入样本与未知表/条件一律拒绝（负向）")
    void injectionSamplesRejected() {
        assertFalse(PurgeQuerySupport.isAllowedWhere("bus_goods; DROP TABLE sys_user", "1=1"));
        assertFalse(PurgeQuerySupport.isAllowedWhere("bus_goods", "1=1 OR 1=1"));
        assertFalse(PurgeQuerySupport.isAllowedWhere("bus_goods", "1=1; DELETE FROM bus_goods"));
        assertFalse(PurgeQuerySupport.isAllowedWhere("unknown_table", "1=1"));
        assertFalse(PurgeQuerySupport.isAllowedWhere(null, "1=1"));
        assertFalse(PurgeQuerySupport.isAllowedWhere("bus_goods", null));
    }

    @Test
    @DisplayName("GATE-01 ★ countWhere 源码必须在拼接前调用白名单校验")
    void countWhereCallsWhitelist() throws Exception {
        String src = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/main/java/com/sunlee/sys/service/PurgeQuerySupport.java")),
                java.nio.charset.StandardCharsets.UTF_8);
        // 活性：确实读到目标方法
        assertTrue(src.contains("long countWhere("), "活性锚点缺失：未找到 countWhere 方法");
        int idx = src.indexOf("long countWhere(");
        int end = src.indexOf("\n    }", idx);
        String method = src.substring(idx, end > 0 ? end : src.length());
        // 白名单校验可以是 isAllowedWhere 本身，也可以是封装它的 requireAllowedWhere
        int guard = method.indexOf("requireAllowedWhere");
        if (guard < 0) {
            guard = method.indexOf("isAllowedWhere");
        }
        assertTrue(guard >= 0,
                "countWhere 必须在拼接 SQL 前调用白名单校验（isAllowedWhere/requireAllowedWhere）");
        assertTrue(guard < method.indexOf("queryForObject"),
                "白名单校验必须发生在 SQL 执行之前");
    }

    @Test
    @DisplayName("T-03 ★ countWhere 对非法输入抛 BusinessException（行为验证）")
    void countWhereRejectsBadInput() {
        PurgeQuerySupport support = new PurgeQuerySupport();
        assertThrows(com.sunlee.sys.exception.BusinessException.class,
                () -> support.countWhere("bus_goods; DROP TABLE", "1=1"),
                "非法表名必须抛异常，不得拼进 SQL");
    }
}
