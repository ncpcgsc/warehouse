package com.sunlee.bus.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记「整笔事务可整体重放」的业务写入口（v1.8.52 / C-01）。
 *
 * <p><b>解决什么</b>：v1.8.51 的 CON-01 止血只做了「把 1213/1205 从内层重试集合中移除」，
 * 避免在同一事务里对死锁做无意义重试、并移除了事务内 {@code Thread.sleep}。
 * 但止血之后，死锁对用户的表现仍是<b>业务失败</b>——需要手工重试。
 * 本注解提供<b>外层整笔重放</b>：捕获 1213/1205 → 退避 → 重跑整个方法。
 *
 * <p><b>为什么必须是「整笔」</b>：1213（{@code ER_LOCK_DEADLOCK}）发生时 InnoDB
 * 会<b>回滚整个事务</b>，此刻事务内的任何语句级重试都无法完成——只有开一个全新事务
 * 从头再来才可能成功。而 1020（{@code ER_CHECKREAD}）是语句级冲突、事务仍存活，
 * 由 {@code GoodsServiceImpl#adjustStock} 的内层循环立即重试，<b>不应</b>走到本注解。
 *
 * <p><b>幂等前提</b>：被标注的方法必须是「数据库单事务内完成」的写方法——
 * 重放时上一次的写入已被 InnoDB 全部回滚，不会重复生效。若方法内部有事务外副作用
 * （写文件、调外部接口、发消息），<b>不要</b>标注本注解，否则重放会重复副作用。
 *
 * <p><b>嵌套安全</b>：切面检测到当前已有活动事务（即本方法是被另一个事务方法内部调用）
 * 时<b>不重试</b>，直接透传——避免在未回滚的事务里做「假重放」。
 *
 * @see DeadlockRetryAspect
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DeadlockRetry {

    /** 最大尝试次数（含首次）。默认 3。 */
    int maxAttempts() default 3;

    /** 首次退避毫秒数，之后按 2 倍递增。默认 40ms。 */
    long initialBackoffMillis() default 40L;
}
