package com.sunlee.sys.config;


import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 接口耗时观测切面（批次 5 · T3）。
 *
 * <p><b>动机</b>（《系统复查报告 v1.8.46 基线》T3）：快照列表、商品分析 TOP500、
 * 库存预警等高频接口此前无任何耗时度量，性能回归只能靠用户体感发现。
 * 本切面对全部 Controller 方法计时，超过阈值输出 WARN，让「哪个接口、慢到什么程度」
 * 在日志里可直接检索（关键字 {@code [慢接口]}）。
 *
 * <p><b>三层观测互补</b>：
 * <ol>
 *   <li>DB 层：MariaDB 慢查询日志（{@code long_query_time=1s}，见 my.ini）——落盘可追溯；</li>
 *   <li>SQL 层：Druid stat 过滤器 {@code slow-sql-millis=500}——连接池维度的语句统计；</li>
 *   <li>接口层（本切面）：{@code >500ms} 记 WARN——定位到具体接口与业务动作。</li>
 * </ol>
 *
 * <p><b>红线 14</b>：只做计时与日志，不吞异常、不改变返回值；
 * 阈值可由 {@code watch.slow-api.millis} 配置，生产默认 500ms。
 *
 * @author sunlee
 */
@Aspect
@Component
@Slf4j
public class SlowApiAspect {

    /** 慢接口告警阈值（毫秒）。默认 500ms，与复查报告 T3 口径一致。
     *  包级可见（非 private）以便单测直接驱动（与 RbacCoverageRunner.failOnUncovered 同惯例）。 */
    @Value("${watch.slow-api.millis:500}")
    long slowMillis;

    /**
     * 拦截全部 Controller（@Controller 与 @RestController 均由
     * {@code @RestController} 元注解 {@code @Controller} 覆盖）的公开方法。
     * 用包匹配而非注解匹配：显式、无代理注解推断歧义，且新增 controller 包自动纳入。
     */
    @Around("execution(* com.sunlee..controller..*.*(..))")
    public Object measureAndWarnIfSlow(ProceedingJoinPoint pjp) throws Throwable {
        long start = System.currentTimeMillis();
        try {
            return pjp.proceed();
        } finally {
            long cost = System.currentTimeMillis() - start;
            if (cost >= slowMillis) {
                log.warn("[慢接口] {} 耗时 {}ms（阈值 {}ms）",
                        pjp.getSignature().toShortString(), cost, slowMillis);
            }
        }
    }
}
