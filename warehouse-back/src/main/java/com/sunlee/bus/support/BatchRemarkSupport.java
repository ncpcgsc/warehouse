package com.sunlee.bus.support;

import org.apache.commons.lang3.StringUtils;

/**
 * 批量单据行级备注取值（v1.8.75 / P2-2）。
 *
 * <p><b>为什么需要它</b>：{@code InportServiceImpl#rowRemark} 与
 * {@code OutboundServiceImpl#rowRemark} 是逐字相同的私有方法（行备注优先、否则回落整单备注、
 * 按列宽截断），两处批量落库各自持有一份。行备注的取值与截断规则一旦只改一处，
 * 入库与出库的备注口径就会静默漂移，故统一至此。
 *
 * <p>本类为纯静态工具，不开事务（红线：新 support 禁加 {@code @Transactional}，
 * 否则破坏调用方编程式事务边界）。
 */
public final class BatchRemarkSupport {

    /** {@code bus_inport.remark} / {@code bus_sales.remark} 列宽（varchar(255)）。 */
    private static final int MAX_REMARK_LEN = 255;

    private BatchRemarkSupport() {
    }

    /**
     * 行级备注：行备注优先，否则用整单备注；列宽 varchar(255) 截断。
     *
     * @param batchRemark 整单备注（可 null；null 与空白均视为未填，回落为空串而非 null）
     * @param itemRemark  行备注（可 null；空白视为未填，回落到整单备注）
     * @return 截断后的备注，长度不超过 255，永不为 null
     */
    public static String rowRemark(String batchRemark, String itemRemark) {
        String raw = StringUtils.isNotBlank(itemRemark)
                ? itemRemark : StringUtils.trimToEmpty(batchRemark);
        return raw.length() > MAX_REMARK_LEN ? raw.substring(0, MAX_REMARK_LEN) : raw;
    }
}
