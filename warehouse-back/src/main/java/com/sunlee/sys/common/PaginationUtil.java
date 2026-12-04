package com.sunlee.sys.common;

/**
 * 分页参数归一化工具（v1.8.47，批次 3 / Q2）。
 *
 * <p><b>为什么需要它</b>：此前 {@code safePage/safeLimit} 在 GoodsController、
 * OperationLogController、OutboundController、InventorySnapshotController、
 * DeptController、PermissionController、MenuController、RequisitionServiceImpl、
 * TransferServiceImpl、StocktakingServiceImpl、ReportQuerySupport 等 10+ 处逐处手写，
 * 且口径漂移：有的默认 10、有的 20、有的 500（全量导出），上限有的 500、
 * 有的<b>不封顶</b>（InventorySnapshotController）。新接口漏写校验时，
 * {@code limit<=0} 会让 MyBatis-Plus 分页插件退化成"不分页"一次拉全表（v1.8.20 BUG-01），
 * 超大 limit 则直接打满 DB（SQL 直传 limit 的场景连插件 maxLimit 都不经过）。
 *
 * <p><b>统一口径</b>（与 {@code MybatisPlusConfig} 分页插件 {@code maxLimit=500} 对齐）：
 * <ul>
 *   <li>页码：{@code null} 或 {@code < 1} → 1；</li>
 *   <li>页大小：{@code null} 或 {@code <= 0} → 默认值（通常 10，个别场景显式传 20/500）；
 *       {@code > 500} → 500。</li>
 * </ul>
 *
 * <p><b>退化入参口径说明</b>：历史上部分站点对 {@code limit<=0} 取 1（
 * {@code Math.max(1, Math.min(...))} 形态），与 GoodsController v1.8.20 的
 * "≤0 → 默认页大小" 不一致。本工具统一为后者 —— 正常入参（null / 正数）行为完全不变，
 * 仅 degenerate 入参（0 / 负数）从"1 行"变为"默认页大小行"，且都远离
 * "退化成不分页拉全表"的真正风险面。
 *
 * <p><b>默认值必须显式传参</b>：本类不提供"隐式默认 10"的重载 —— 各调用点的默认页大小
 * 是有业务含义的（表格 10、选货弹窗 20、全量报表 500），显式传参使口径可审计，
 * 也避免 {@code safeLimit(null)} 的 Integer/Long 重载歧义。
 */
public final class PaginationUtil {

    /** 缺省页大小：与前端表格默认一致（v1.8.20 起 GoodsController 同口径）。 */
    public static final int DEFAULT_LIMIT = 10;

    /** 单页上限：与 {@code MybatisPlusConfig} 分页插件 {@code maxLimit} 对齐，防止单次请求拉爆数据库。 */
    public static final int MAX_LIMIT = 500;

    private PaginationUtil() {
        // 工具类禁止实例化
    }

    /**
     * 页码归一化：null 或小于 1 → 1。
     *
     * @param page 原始页码
     * @return 合法页码（&gt;= 1）
     */
    public static int safePage(Integer page) {
        return (page == null || page < 1) ? 1 : page;
    }

    /**
     * 页码归一化（long 入参）：null 或小于 1 → 1。
     *
     * @param page 原始页码
     * @return 合法页码（&gt;= 1）
     */
    public static long safePage(Long page) {
        return (page == null || page < 1) ? 1L : page;
    }

    /**
     * 页大小归一化（int 入参）：null/非正 → defaultLimit，超过 {@link #MAX_LIMIT} → {@link #MAX_LIMIT}。
     *
     * @param limit        原始页大小
     * @param defaultLimit 默认页大小（调用点显式声明业务口径）
     * @return 合法页大小（1 &lt;= n &lt;= {@link #MAX_LIMIT}）
     */
    public static int safeLimit(Integer limit, int defaultLimit) {
        if (limit == null || limit <= 0) {
            return defaultLimit;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /**
     * 页大小归一化（long 入参，与 MyBatis-Plus {@code Page} 构造签名自然衔接）。
     *
     * @param limit        原始页大小
     * @param defaultLimit 默认页大小（调用点显式声明业务口径）
     * @return 合法页大小（1 &lt;= n &lt;= {@link #MAX_LIMIT}）
     */
    public static long safeLimit(Long limit, long defaultLimit) {
        if (limit == null || limit <= 0) {
            return defaultLimit;
        }
        return Math.min(limit, MAX_LIMIT);
    }
}
