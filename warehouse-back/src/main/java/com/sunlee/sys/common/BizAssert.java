package com.sunlee.sys.common;

import java.math.BigDecimal;

import com.sunlee.sys.exception.BusinessException;
import org.springframework.util.CollectionUtils;

import java.util.Collection;
import java.util.Objects;

/**
 * 业务断言工具：统一"参数/状态校验失败 → 抛 BusinessException"的写法。
 *
 * <p><b>为什么需要它</b>：本系统各 Service 里散落着大量
 * {@code if (xxx) { throw new BusinessException("..."); }}，语义重复且容易被漏写。
 * 收敛为具名断言后，校验意图一目了然，且提示文案统一走
 * {@link BusinessException}（会被 Controller 捕获并原样返回给前端，
 * 不会落到 {@code @ExceptionHandler(Exception.class)} 兜底变成"系统繁忙"）。
 *
 * <p><b>设计约束</b>：
 * <ul>
 *   <li>只抛 {@link BusinessException}，不吞异常、不返回布尔值让调用方忘记处理；</li>
 *   <li>所有整型比较使用 {@link Objects#equals} 常量前置，避免 {@code Integer} 拆箱 NPE
 *       （本系统 {@code bus_*} 表大量字段为 {@code int DEFAULT NULL}）；</li>
 *   <li>不引入任何新依赖，仅使用 JDK 与 Spring 已有工具。</li>
 * </ul>
 *
 * <p><b>v1.8.47 迁包（批次 3 / M1 高-2）</b>：原位于 {@code com.sunlee.bus.support}，
 * 而 sys 域（如 {@code UserController}）需要它做参数校验 —— 形成
 * {@code sys.controller → bus.support.BizAssert → sys.exception} 的包环依赖。
 * 迁入 {@code sys.common}（横切工具层，与 {@code Constast}/{@code WebUtils} 同级）后：
 * sys 域调用不再下穿 bus 包，bus 域调用方向（bus → sys.common）与既有
 * {@code GoodsImportSupport → Constast} 一致，包环解除。
 *
 * @author sunlee
 */
public final class BizAssert {

    private BizAssert() {
        // 工具类禁止实例化
    }

    /**
     * 断言条件成立。
     *
     * @param expression 期望为 true 的条件
     * @param message    不成立时的提示文案
     * @throws BusinessException 条件不成立
     */
    public static void isTrue(boolean expression, String message) {
        if (!expression) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言对象非空。
     *
     * @param obj     待校验对象
     * @param message 为空时的提示文案
     * @throws BusinessException 对象为 null
     */
    public static void notNull(Object obj, String message) {
        if (obj == null) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言字符串有实际内容（非 null 且 trim 后非空）。
     *
     * @param str     待校验字符串
     * @param message 为空时的提示文案
     * @throws BusinessException 字符串为空
     */
    public static void notBlank(String str, String message) {
        if (str == null || str.trim().isEmpty()) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言集合非空。
     *
     * @param coll    待校验集合
     * @param message 为空时的提示文案
     * @throws BusinessException 集合为 null 或空
     */
    public static void notEmpty(Collection<?> coll, String message) {
        if (CollectionUtils.isEmpty(coll)) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言整数非空且为正数（&gt; 0），用于数量类参数校验。
     *
     * @param number  待校验数量，可为 null
     * @param message 不合法时的提示文案
     * @throws BusinessException 数量为 null 或非正数
     */
    public static void positive(Integer number, String message) {
        if (number == null || number <= 0) {
            throw new BusinessException(message);
        }
    }

    /**
     * v1.5.4 数量小数化：BigDecimal 版本的正数断言。
     */
    public static void positive(BigDecimal number, String message) {
        if (number == null || number.signum() <= 0) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言整数非空且非负（&gt;= 0），用于实盘数量等允许为 0 的校验。
     *
     * @param number  待校验数量，可为 null
     * @param message 不合法时的提示文案
     * @throws BusinessException 数量为 null 或负数
     */
    public static void notNegative(Integer number, String message) {
        if (number == null || number < 0) {
            throw new BusinessException(message);
        }
    }

    /**
     * v1.5.4 数量小数化：BigDecimal 版本的非负断言（两位小数数量）。
     */
    public static void notNegative(BigDecimal number, String message) {
        if (number == null || number.signum() < 0) {
            throw new BusinessException(message);
        }
    }

    /**
     * 断言两个 {@code Integer} 不相等——用于"调出方 ≠ 调入方"这类校验。
     *
     * <p>说明：两者同时为 null 时视为"相等"（均未选择），会抛异常，
     * 因此调用方需先各自做非空校验。
     *
     * @param a       值 A
     * @param b       值 B
     * @param message 相等时的提示文案
     * @throws BusinessException 两值相等
     */
    public static void notEqual(Integer a, Integer b, String message) {
        if (Objects.equals(a, b)) {
            throw new BusinessException(message);
        }
    }
}
