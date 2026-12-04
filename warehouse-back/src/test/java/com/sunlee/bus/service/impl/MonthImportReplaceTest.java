package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.33「按月份导入」回归：导入前先清空本次涉及月份，再写入新数据。
 *
 * <p><b>核心断言</b>：
 * <ol>
 *   <li>重复导入同一月份<strong>不翻倍</strong>（旧数据被软删替换）；</li>
 *   <li>净额冲销与重新入库相互抵消 ⇒ 恒等式① {@code Σgoods == Σstock} 全程成立，
 *       且 Σgoods 数值回到基线（账本没被"清空"动作带走库存）；</li>
 *   <li>月份非法 / 涉及月份数超上限时<strong>拒绝且零副作用</strong>
 *       （红线 51 精神：破坏性闸门必须断言"拒绝后数据没变"）。</li>
 * </ol>
 *
 * <p><b>测试隔离（红线 11）</b>：所有单据落在 1999 年（远离一切报表口径），
 * 且整个测试方法 {@code @Transactional @Rollback}，结束后自动还原。
 *
 * <p><b>运行环境</b>：需 DB 在线（红线 39/56）。
 */
@DisplayName("v1.8.33 按月份导入（先清空该月份再写入）")
class MonthImportReplaceTest extends AbstractDbTest {

    @Autowired private InportServiceImpl inportService;
    @Autowired private OutboundServiceImpl outboundService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private com.sunlee.bus.service.IGoodsService goodsService;
    @Autowired private com.sunlee.bus.service.IProviderService providerService;
    @Autowired private com.sunlee.bus.service.ICustomerService customerService;
    @Autowired private com.sunlee.bus.mapper.BusStockMapper stockMapper;

    private static final int CENTER_STOCK = 999999;

    /** 动态夹具：每次从当前数据库选取真实存在的商品/供应商/部门（红线 64：禁硬编码业务主键） */
    private int goodsId;
    private int providerId;
    private int customerId;

    /** 测试月份：1999 年，现场零业务数据，且与所有报表口径隔离 */
    private static final String M_IN = "199901";
    private static final String M_OUT = "199902";
    private static final BigDecimal QTY = new BigDecimal("5");

    @org.junit.jupiter.api.BeforeEach
    void precheck() {
        com.sunlee.bus.entity.Goods goods = goodsService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Goods>()
                .eq("isdelete", 0)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertTrue(goods != null && goods.getId() != null, "测试前置失败：数据库中没有任何可用商品（夹具失效）");
        this.goodsId = goods.getId();

        com.sunlee.bus.entity.Provider provider = providerService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Provider>()
                .eq("available", 1)
                // v1.8.44：排除「期初」供应商 —— 期初单 month 恒为「期初」，不参与按月份清空，
                // 若夹具选到它（现场 id 最小供应商恰为「期初」），本测试的 yyyyMM 断言会全部失效（红线 64）。
                .ne("providername", "期初")
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertTrue(provider != null && provider.getId() != null, "测试前置失败：数据库中没有任何可用供应商（夹具失效）");
        this.providerId = provider.getId();

        com.sunlee.bus.entity.Customer customer = customerService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Customer>()
                .ne("id", CENTER_STOCK)
                .eq("available", 1)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertTrue(customer != null && customer.getId() != null, "测试前置失败：数据库中没有任何可用部门（夹具失效）");
        this.customerId = customer.getId();

        // 为中心仓按 bus_goods 当前数量预灌所有商品的库存，确保测试开始时全局恒等式 Σgoods == Σstock 成立
        jdbcTemplate.update(
                "INSERT INTO bus_stock (goods_id, customer_id, number) " +
                        "SELECT id, ?, number FROM bus_goods WHERE isdelete = 0 " +
                        "ON DUPLICATE KEY UPDATE number = VALUES(number)",
                CENTER_STOCK);
        // 公司总量 bus_goods.number 预灌：出库导入会扣 bus_goods.number（非 bus_stock），
        // 现场库首商品 number 可能 < 扣减量（QTY=5×2=10），必须先灌足（自动分配中心仓，恒等式同步 +seed）
        goodsService.adjustStock(goodsId, new BigDecimal("100"));
    }

    // ---------------- 断言辅助 ----------------

    private BigDecimal goodsSum() {
        BigDecimal v = jdbcTemplate.queryForObject("SELECT IFNULL(SUM(number),0) FROM bus_goods", BigDecimal.class);
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal stockSum() {
        BigDecimal v = jdbcTemplate.queryForObject("SELECT IFNULL(SUM(number),0) FROM bus_stock", BigDecimal.class);
        return v == null ? BigDecimal.ZERO : v;
    }

    private int activeInport(String month) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_inport WHERE `month` = ? AND isdelete = 0", Integer.class, month);
        return n == null ? 0 : n;
    }

    private int activeSales(String month) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_sales WHERE `month` = ? AND isdelete = 0", Integer.class, month);
        return n == null ? 0 : n;
    }

    private Inport inport(String month) {
        Inport i = new Inport();
        i.setProviderid(providerId);
        i.setGoodsid(goodsId);
        i.setNumber(QTY);
        i.setInportprice(new BigDecimal("1"));
        i.setPaytype("微信");
        // 时间故意给"当前"，月份由显式列决定 —— 顺带验证跨月补录场景（时间≠月份）
        i.setInporttime(new Date());
        i.setOperateperson("QA3-月份导入测试");
        i.setRemark("QA3-月份导入测试");
        i.setMonth(month);
        return i;
    }

    private Outbound outbound(String month) {
        Outbound o = new Outbound();
        o.setCustomerid(customerId);
        o.setGoodsid(goodsId);
        o.setNumber(QTY);
        o.setSaleprice(new BigDecimal("1"));
        o.setPaytype("微信");
        o.setSalestime(new Date());
        o.setOperateperson("QA3-月份导入测试");
        o.setRemark("QA3-月份导入测试");
        // deptid 留空 = 自动分配（中心仓优先级联），与现场 100% 中心仓模式一致
        o.setMonth(month);
        return o;
    }

    private static void assertMoney(String msg, BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), msg + "（期望 " + expected + "，实际 " + actual + "）");
    }

    // ---------------- 闸门类：拒绝 + 零副作用 ----------------

    @Test
    @DisplayName("T-M1 月份非法 → 拒绝导入，且零副作用（不清空、不改库存）")
    void rejectIllegalMonth() {
        BigDecimal base = goodsSum();
        // 199913 = 13 月，格式是 6 位数字但月份非法
        BusinessException ex = assertThrows(BusinessException.class,
                () -> inportService.importReplaceByMonths(List.of(inport("199913"))),
                "月份非法必须拒绝");
        assertEquals(0, activeInport("199913"), "拒绝后不得留下任何数据");
        assertMoney("拒绝后库存必须零变化", base, goodsSum());
        assertMoney("恒等式① 必须成立", goodsSum(), stockSum());
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("未清空"),
                "错误提示必须明确告知用户数据未被修改，实际：" + ex.getMessage());
    }

    @Test
    @DisplayName("T-M2 涉及月份数超过 12 → 拒绝导入，且零副作用")
    void rejectTooManyMonths() {
        BigDecimal base = goodsSum();
        List<Inport> rows = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            rows.add(inport(String.format("1999%02d", i)));
        }
        rows.add(inport("200001")); // 第 13 个月份
        BusinessException ex = assertThrows(BusinessException.class,
                () -> inportService.importReplaceByMonths(rows),
                "涉及月份数超上限必须拒绝（否则一次导入可能清空整库）");
        assertMoney("拒绝后库存必须零变化", base, goodsSum());
        for (int i = 1; i <= 12; i++) {
            assertEquals(0, activeInport(String.format("1999%02d", i)), "拒绝后不得留下任何数据");
        }
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("超过上限"),
                "错误提示必须说明超限，实际：" + ex.getMessage());
    }

    @Test
    @DisplayName("T-M3 空行集合 → 拒绝导入，且零副作用")
    void rejectEmptyRows() {
        BigDecimal base = goodsSum();
        assertThrows(BusinessException.class, () -> inportService.importReplaceByMonths(List.of()));
        assertMoney("拒绝后库存必须零变化", base, goodsSum());
    }

    // ---------------- 期初（v1.8.44 方案 A） ----------------

    /** 动态取「期初」供应商 id（红线 64：禁硬编码业务主键）；无期初供应商则跳过 */
    private Integer openingProviderId() {
        com.sunlee.bus.entity.Provider p = providerService.getOne(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Provider>()
                        .eq("providername", "期初").last("LIMIT 1"), false);
        return p != null ? p.getId() : null;
    }

    @Test
    @DisplayName("T-M8 期初供应商入库：month 恒为「期初」，无视显式月份列（save 路径）")
    void openingInportMonthForced() {
        Integer openingId = openingProviderId();
        if (openingId == null) {
            return; // 现场无期初供应商时跳过（不依赖夹具存在性）
        }
        Inport i = inport(M_IN); // 显式月份 199901
        i.setProviderid(openingId);
        // 经 save 落库（@Transactional @Rollback 自动还原）
        inportService.save(i);
        String actual = jdbcTemplate.queryForObject(
                "SELECT `month` FROM bus_inport WHERE id = ?", String.class, i.getId());
        assertEquals("期初", actual, "期初供应商入库的 month 必须落「期初」，而不是显式月份");
    }

    @Test
    @DisplayName("T-M9 期初单参与 importReplaceByMonths 时，不进入清空集合（方案 A：永不按月份清空）")
    void openingInportExcludedFromPurge() {
        Integer openingId = openingProviderId();
        if (openingId == null) {
            return;
        }
        // 期初单：month 由 save 强制为「期初」；构造两行确认其不触发 yyyyMM 清空匹配
        Inport a = inport(M_IN);
        a.setProviderid(openingId);
        Inport b = inport(M_IN);
        b.setProviderid(openingId);
        // importReplaceByMonths 内部：期初单 month='期初' 被跳过收集，months 集合为空 →
        // purgeByMonths(空) 返回 0，随后 save 各落一条（month='期初'）
        int purged = inportService.importReplaceByMonths(List.of(a, b));
        assertEquals(0, purged, "期初单不参与按月份清空，purged 必须为 0");
        Integer openingCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_inport WHERE isdelete = 0 AND `month` = '期初'", Integer.class);
        // 至少包含本测试落库的 2 条（历史期初单 + 2）
        assertTrue(openingCount != null && openingCount >= 2,
                "期初单应落 month='期初'（当前 " + openingCount + " 条）");
    }

    // ---------------- 入库：按月份替换 ----------------

    @Test
    @DisplayName("T-M4 入库首次导入：清空数 0，落 2 行，月份正确，库存 +10")
    void inportFirstImport() {
        BigDecimal base = goodsSum();
        int purged = inportService.importReplaceByMonths(List.of(inport(M_IN), inport(M_IN)));
        assertEquals(0, purged, "首次导入该月份，无历史数据可清");
        assertEquals(2, activeInport(M_IN), "应写入 2 行");
        assertMoney("库存应 +10", base.add(new BigDecimal("10")), goodsSum());
        assertMoney("恒等式① 必须成立", goodsSum(), stockSum());
    }

    @Test
    @DisplayName("T-M5 入库重复导入同月：清空 2 行、总数仍为 2（不翻倍），库存回到基线")
    void inportReImportNotDuplicated() {
        BigDecimal base = goodsSum();
        inportService.importReplaceByMonths(List.of(inport(M_IN), inport(M_IN)));

        BigDecimal afterFirst = goodsSum();
        int purged = inportService.importReplaceByMonths(List.of(inport(M_IN), inport(M_IN)));
        assertEquals(2, purged, "第二次导入应清空上一轮的 2 行");
        assertEquals(2, activeInport(M_IN), "重复导入不得让该月数据翻倍");
        assertMoney("冲销与重加必须抵消，库存回到首次导入后的值", afterFirst, goodsSum());

        // 用"不同数量"再导一次，验证替换是"按新数据为准"而非"累加"
        Inport bigger = inport(M_IN);
        bigger.setNumber(new BigDecimal("8"));
        int purged2 = inportService.importReplaceByMonths(List.of(bigger));
        assertEquals(2, purged2, "应清空上一轮的 2 行");
        assertEquals(1, activeInport(M_IN), "该月最终只剩新导入的 1 行");
        assertMoney("库存应为基线 +8（旧 10 被冲销、新 8 写入）",
                base.add(new BigDecimal("8")), goodsSum());
        assertMoney("恒等式① 必须成立", goodsSum(), stockSum());
    }

    // ---------------- 出库：按月份替换 ----------------

    @Test
    @DisplayName("T-M6 出库首次导入：清空数 0，落 2 行，库存 −10")
    void outboundFirstImport() {
        BigDecimal base = goodsSum();
        int purged = outboundService.importReplaceByMonths(List.of(outbound(M_OUT), outbound(M_OUT)));
        assertEquals(0, purged);
        assertEquals(2, activeSales(M_OUT));
        assertMoney("库存应 −10", base.subtract(new BigDecimal("10")), goodsSum());
        assertMoney("恒等式① 必须成立", goodsSum(), stockSum());
    }

    @Test
    @DisplayName("T-M7 出库重复导入同月：清空 2 行、总数仍为 2，库存回到基线")
    void outboundReImportNotDuplicated() {
        BigDecimal base = goodsSum();
        outboundService.importReplaceByMonths(List.of(outbound(M_OUT), outbound(M_OUT)));
        BigDecimal afterFirst = goodsSum();

        int purged = outboundService.importReplaceByMonths(List.of(outbound(M_OUT), outbound(M_OUT)));
        assertEquals(2, purged, "第二次导入应清空上一轮的 2 行");
        assertEquals(2, activeSales(M_OUT), "重复导入不得让该月数据翻倍");
        assertMoney("冲销与重扣必须抵消", afterFirst, goodsSum());

        // 反向验证：只导 1 行数量 8 → 库存应为 base −8
        Outbound smaller = outbound(M_OUT);
        smaller.setNumber(new BigDecimal("8"));
        int purged2 = outboundService.importReplaceByMonths(List.of(smaller));
        assertEquals(2, purged2);
        assertEquals(1, activeSales(M_OUT));
        assertMoney("库存应为基线 −8", base.subtract(new BigDecimal("8")), goodsSum());
        assertMoney("恒等式① 必须成立", goodsSum(), stockSum());
    }
}
