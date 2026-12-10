package com.sunlee.bus.support;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.common.PayTypeConst;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.77：Excel 覆盖导入期初行的 paytype 落库验证（真实 DB 集成）。
 *
 * <p>单元测试（ImportWriteSupportBehaviorV1874Test T-06）验证的是「构造出的实体字段」；
 * 本测试再往前一步，用真实 JdbcTemplate 走完 writeInports → saveBatch → 数据库落库，
 * 再查回断言 paytype='期初'。这是「下次导入不会再出错」最贴近现场的证据。
 *
 * <p><b>隔离</b>：继承 {@link AbstractDbTest} → warehouse_test + @Transactional @Rollback，
 * 全程不碰生产库，方法结束自动回滚（红线 11/39/56）。
 *
 * <p><b>夹具（红线 64）</b>：动态选取测试库真实存在的「期初」供应商与有效商品，
 * 禁硬编码业务主键；单号用 QA3 前缀 + 时间戳，不复用任何生产/历史单号。
 */
@DisplayName("v1.8.77 期初 paytype 落库集成门禁")
class OpeningPaytypeDbV1877Test extends AbstractDbTest {

    @Autowired private ImportWriteSupport writeSupport;
    @Autowired private IGoodsService goodsService;
    @Autowired private IProviderService providerService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private int goodsId;
    private String openingProviderName;

    @BeforeEach
    void fixtures() {
        Goods goods = goodsService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Goods>()
                .eq("isdelete", 0).orderByAsc("id").last("LIMIT 1"));
        assertNotNull(goods, "夹具失效：测试库无可用商品");
        goodsId = goods.getId();

        Provider opening = providerService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Provider>()
                .eq("providername", PayTypeConst.OPENING).orderByAsc("id").last("LIMIT 1"));
        assertNotNull(opening, "夹具失效：测试库无「期初」供应商");
        openingProviderName = opening.getProvidername();
    }

    @Test
    @DisplayName("D-01 期初行经 writeInports 落库后 paytype='期初'（覆盖导入端到端）")
    void openingRowPersistsPaytype() {
        String no = "QA3-OPEN-" + System.currentTimeMillis();
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("入库单号", no);
        rec.put("入库日期", new Date(0L));
        rec.put("供应商", openingProviderName);
        rec.put("月份", "199901"); // 显式自然月，验证期初判定优先：仍应落「期初」
        rec.put("仓管", "QA3");
        rec.put("数量", new BigDecimal("1"));
        rec.put("单价", new BigDecimal("2"));
        rec.put("产品编码", jdbcTemplate.queryForObject(
                "SELECT productcode FROM bus_goods WHERE id=?", String.class, goodsId));

        int n = writeSupport.writeInports(List.of(rec),
                Map.of(openingProviderName, fixtureProviderId()), Map.of(rec.get("产品编码").toString(), goodsId));
        assertEquals(1, n);

        Map<String, Object> saved = jdbcTemplate.queryForMap(
                "SELECT month, paytype FROM bus_inport WHERE id=?", no);
        assertEquals("期初", saved.get("month"), "期初供应商应忽略显式月份落「期初」");
        assertEquals(PayTypeConst.OPENING, saved.get("paytype"),
                "期初行 paytype 必须落「期初」，否则报表期初行归零");
    }

    private int fixtureProviderId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM bus_provider WHERE providername=? ORDER BY id LIMIT 1",
                Integer.class, openingProviderName);
    }
}
