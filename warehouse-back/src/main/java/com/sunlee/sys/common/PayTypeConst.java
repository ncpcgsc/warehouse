package com.sunlee.sys.common;

/**
 * 付款方式常量。系统中所有 paytype 字段写入/默认值统一引用此枚举，避免散落 magic string。
 *
 * @author sunlee
 */
public final class PayTypeConst {

    /** 现金 */
    public static final String CASH = "现金";

    /** 转账 */
    public static final String TRANSFER = "转账";

    /** 支票 */
    public static final String CHECK = "支票";

    /** 挂账 */
    public static final String ON_CREDIT = "挂账";

    /**
     * 期初（v1.8.56）：期初建账入库单专用付款方式。
     *
     * <p>报表期初行（{@code InportMapper.queryOpeningAmount}）按 {@code paytype='期初'} 取数，
     * 月度入库汇总则排除该值。供应商名为「期初」的入库单必须落此值，
     * 否则期初金额会被误计入首个自然月的入库金额、报表期初行显示 0。
     */
    public static final String OPENING = "期初";

    /** 默认付款方式（用户未指定时的兜底值） */
    public static final String DEFAULT = CASH;

    private PayTypeConst() {
        // 工具类不允许实例化
    }
}
