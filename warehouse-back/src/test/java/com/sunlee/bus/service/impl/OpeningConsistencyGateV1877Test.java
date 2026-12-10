package com.sunlee.bus.service.impl;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.77：期初单据 month/paytype 同源校验（fail-closed）的判别力测试。
 *
 * <p>历史 bug：Excel 覆盖导入只落 month='期初' 而漏落 paytype，报表期初行归零、
 * 期初金额被并入首个自然月。写入侧已修复（ImportWriteSupport），这里锁定第二道闸门：
 * 只要库中出现字段不同源的行，verifyLedgerIdentity 必须抛异常中止导入。
 *
 * <p>断言设计：分别用「不一致=2」与「不一致=0」两个独立期望值驱动 mock，
 * 验证闸门既能检出缺陷、也不误伤正常数据（避免自证恒真）。
 */
@DisplayName("v1.8.77 期初字段同源闸门")
class OpeningConsistencyGateV1877Test {

    private StockRecomputeService service;
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        service = new StockRecomputeService();
        jdbcTemplate = mock(JdbcTemplate.class);
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbcTemplate);
        // 恒等式前置校验：Σstock = Σgoods = 100，先让其通过再测期初闸门
        when(jdbcTemplate.queryForObject(anyString(), eq(Object.class))).thenReturn("100");
    }

    /** 让第 N 次 queryForObject 返回指定值（第 3 次为期初不一致计数） */
    private void stubMismatch(long mismatch) {
        org.mockito.Mockito.reset(jdbcTemplate);
        when(jdbcTemplate.queryForObject(anyString(), eq(Object.class)))
                .thenReturn("100", "100", String.valueOf(mismatch));
    }

    @Test
    @DisplayName("G-01 期初字段不一致 2 行 → 抛 BusinessException 中止导入")
    void mismatchAborts() {
        stubMismatch(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.verifyLedgerIdentity());
        assertTrue(ex.getMessage().contains("2") && ex.getMessage().contains("期初"),
                "异常信息应含不一致行数与「期初」关键字，实际：" + ex.getMessage());
    }

    @Test
    @DisplayName("G-02 期初字段完全一致 0 行 → 校验通过（不误伤正常数据）")
    void consistentPasses() {
        stubMismatch(0);
        assertDoesNotThrow(() -> service.verifyLedgerIdentity());
    }
}
