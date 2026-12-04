package com.sunlee.sys.config;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 接口耗时观测切面回归（批次 5 · T3）。
 *
 * <p>锁死三个契约：① 返回值原样透传；② 业务异常不被切面吞掉（红线：日志切面不得改变行为）；
 * ③ 慢路径（超阈值）同样返回原值。计时本身不作精确断言（避免 flaky），
 * 只锁「观测不侵入业务」这一底线。
 */
class SlowApiAspectTest {

    private final SlowApiAspect aspect = new SlowApiAspect();

    private ProceedingJoinPoint pjpReturning(Object value) throws Throwable {
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.toShortString()).thenReturn("DummyController.handle(..)");
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenReturn(value);
        return pjp;
    }

    @Test
    @DisplayName("T-SL-01 正常返回：切面原样透传返回值")
    void returnsProceedValue() throws Throwable {
        aspect.slowMillis = 10_000;
        assertEquals("ok", aspect.measureAndWarnIfSlow(pjpReturning("ok")));
    }

    @Test
    @DisplayName("T-SL-02 业务异常必须穿透（切面不得吞异常）")
    void exceptionPropagates() throws Throwable {
        aspect.slowMillis = 10_000;
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.toShortString()).thenReturn("DummyController.handle(..)");
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenThrow(new IllegalStateException("boom"));
        assertThrows(IllegalStateException.class, () -> aspect.measureAndWarnIfSlow(pjp));
    }

    @Test
    @DisplayName("T-SL-03 慢路径（超阈值）返回值不变、只加日志")
    void slowPathKeepsReturnValue() throws Throwable {
        aspect.slowMillis = 0; // 任何耗时都会命中慢分支
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.toShortString()).thenReturn("DummyController.handle(..)");
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            Thread.sleep(5);
            return 42;
        });
        assertEquals(42, aspect.measureAndWarnIfSlow(pjp));
    }
}
