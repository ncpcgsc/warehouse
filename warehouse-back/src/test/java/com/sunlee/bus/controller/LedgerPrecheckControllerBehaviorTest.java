package com.sunlee.bus.controller;

import com.sunlee.bus.ledger.LedgerPrecheckService;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 阶段 1（I-1）：LedgerPrecheckController 鉴权门单测。
 * 无登录态（非超管）时必须短路拒绝，且不得触发预检服务。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("LedgerPrecheckController：非超管拒绝且不触发预检")
class LedgerPrecheckControllerBehaviorTest {

    @Mock
    private LedgerPrecheckService ledgerPrecheckService;

    @InjectMocks
    private LedgerPrecheckController controller;

    @Test
    void precheck_rejectsNonSuperAdmin() {
        ResultObj r = controller.precheck();

        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("权限不足，仅超级管理员可执行账本重建预检", r.getMsg());
        verifyNoInteractions(ledgerPrecheckService);
    }
}
