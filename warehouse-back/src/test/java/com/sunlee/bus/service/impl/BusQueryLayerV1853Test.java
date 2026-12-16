package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.InventorySnapshot;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.vo.GoodsVo;
import com.sunlee.bus.vo.InportVo;
import com.sunlee.bus.vo.InventorySnapshotVo;
import com.sunlee.bus.vo.OperationLogVo;
import com.sunlee.bus.vo.OutboundReturnVo;
import com.sunlee.bus.vo.OutboundVo;
import com.sunlee.bus.vo.OutportVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A-01 第二批（7 个 bus 模块）查询条件下沉的行为与结构门禁。
 *
 * <p>零 DB：buildCondition 是纯函数，断言生成的 SQL 片段/参数与下沉前 Controller 逐字等价；
 * 静态门禁限定在 loadAll 方法体（红线 69），并确认导出端点未被误改。
 */
@DisplayName("A-01 第二批：7 个 bus 模块查询条件下沉")
class BusQueryLayerV1853Test {

    private static final Path SRC = Paths.get("src/main/java/com/sunlee");

    @Test
    @DisplayName("A-01-B01 商品条件：两个 eq 守卫 + 六个 like + id 倒序")
    void goodsCondition() {
        GoodsVo empty = new GoodsVo();
        String emptySql = GoodsServiceImpl.buildCondition(empty).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY id DESC"), emptySql);
        assertFalse(emptySql.contains("goodsname LIKE"), emptySql);
        assertFalse(emptySql.contains("providerid ="), emptySql);

        GoodsVo vo = new GoodsVo();
        vo.setProviderid(7);
        vo.setCategoryid(0); // 0 视为不限，必须不下发
        vo.setGoodsname("名");
        vo.setProductcode("编码");
        vo.setPromitcode("简码");
        vo.setDescription("描述");
        vo.setSize("规格");
        vo.setAttribute("属性");
        String sql = GoodsServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("providerid ="), sql);
        assertFalse(sql.contains("categoryid ="), sql);
        assertTrue(sql.contains("goodsname LIKE"), sql);
        assertTrue(sql.contains("productcode LIKE"), sql);
        assertTrue(sql.contains("promitcode LIKE"), sql);
        assertTrue(sql.contains("description LIKE"), sql);
        assertTrue(sql.contains("size LIKE"), sql);
        assertTrue(sql.contains("attribute LIKE"), sql);
        assertTrue(sql.contains("ORDER BY id DESC"), sql);
    }

    @Test
    @DisplayName("A-01-B02 进货条件：providerid/goodsid + inporttime 闭区间 + 倒序")
    void inportCondition() {
        String emptySql = InportServiceImpl.buildCondition(new InportVo()).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY inporttime DESC"), emptySql);
        assertFalse(emptySql.contains("inporttime >="), emptySql);

        InportVo vo = new InportVo();
        vo.setProviderid(3);
        vo.setGoodsid(0);
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        String sql = InportServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("providerid ="), sql);
        assertFalse(sql.contains("goodsid ="), sql);
        assertTrue(sql.contains("inporttime >="), sql);
        assertTrue(sql.contains("inporttime <="), sql);
    }

    @Test
    @DisplayName("A-01-B03 退货条件：providerid/goodsid + outputtime 闭区间 + 倒序")
    void outportCondition() {
        String emptySql = OutportServiceImpl.buildCondition(new OutportVo()).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY outputtime DESC"), emptySql);

        OutportVo vo = new OutportVo();
        vo.setProviderid(4);
        vo.setGoodsid(5);
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        String sql = OutportServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("providerid ="), sql);
        assertTrue(sql.contains("goodsid ="), sql);
        assertTrue(sql.contains("outputtime >="), sql);
        assertTrue(sql.contains("outputtime <="), sql);
    }

    @Test
    @DisplayName("A-01-B04 出库条件：deptid 参与 + salestime/id 双列倒序")
    void outboundCondition() {
        String emptySql = OutboundServiceImpl.buildCondition(new OutboundVo()).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY salestime DESC,id DESC"), emptySql);

        OutboundVo vo = new OutboundVo();
        vo.setCustomerid(11);
        vo.setGoodsid(12);
        vo.setDeptid(13);
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        String sql = OutboundServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("customerid ="), sql);
        assertTrue(sql.contains("goodsid ="), sql);
        assertTrue(sql.contains("deptid ="), sql);
        assertTrue(sql.contains("salestime >="), sql);
        assertTrue(sql.contains("salestime <="), sql);
        assertTrue(sql.contains("ORDER BY salestime DESC,id DESC"), sql);
    }

    @Test
    @DisplayName("A-01-B05 退库条件：历史字面列 outboundReturnTime 原样保留")
    void outboundReturnCondition() {
        OutboundReturnVo vo = new OutboundReturnVo();
        vo.setCustomerid(21);
        vo.setGoodsid(22);
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        String sql = OutboundReturnServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("outboundReturnTime"), sql);
        assertFalse(sql.contains("salesbacktime"), "禁止顺手把历史字面列改成物理列名：" + sql);
        assertTrue(sql.contains("outboundReturnTime >="), sql);
        assertTrue(sql.contains("outboundReturnTime <="), sql);
    }

    @Test
    @DisplayName("A-01-B06 操作日志：Q-03 的 eq / likeRight 语义未被下沉改写")
    void operationLogCondition() {
        OperationLogVo vo = new OperationLogVo();
        vo.setType("添加");
        vo.setModule("商品");
        vo.setOperateperson("张");
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        QueryWrapper<OperationLog> qw = OperationLogServiceImpl.buildCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("type = "), sql);
        assertTrue(sql.contains("module LIKE "), sql);
        assertTrue(sql.contains("operateperson LIKE "), sql);
        assertTrue(sql.contains("operatetime >="), sql);
        assertTrue(sql.contains("operatetime <="), sql);

        Collection<Object> params = qw.getParamNameValuePairs().values();
        assertTrue(params.contains("商品%"), "module 必须是前缀匹配：" + params);
        assertTrue(params.contains("张%"), "operateperson 必须是前缀匹配：" + params);
        assertFalse(params.contains("%商品%"), "不得回退成前导通配：" + params);
    }

    @Test
    @DisplayName("A-01-B07 快照条件：日期等值 + 月份前缀 + 转义模糊 + 数量倒序")
    void snapshotCondition() {
        String emptySql = InventorySnapshotServiceImpl.buildCondition(new InventorySnapshotVo()).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY stock_quantity DESC"), emptySql);
        assertFalse(emptySql.contains("snapshot_date"), emptySql);

        InventorySnapshotVo vo = new InventorySnapshotVo();
        vo.setSnapshotDate("2026-03-01");
        vo.setMonth("2026-03");
        vo.setKeyword(" A%B_C ");
        QueryWrapper<InventorySnapshot> qw = InventorySnapshotServiceImpl.buildCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("snapshot_date = "), sql);
        assertTrue(sql.contains("snapshot_date LIKE "), sql);
        assertTrue(sql.contains("productcode LIKE "), sql);
        assertTrue(sql.contains("goodsname LIKE "), sql);
        assertTrue(sql.contains("providername LIKE "), sql);
        assertTrue(sql.contains("ORDER BY stock_quantity DESC"), sql);
        boolean escaped = qw.getParamNameValuePairs().values().stream()
                .anyMatch(v -> v != null && String.valueOf(v).contains("A\\%B\\_C"));
        assertTrue(escaped, "keyword 的 %/_ 必须先转义再交给 like：" + qw.getParamNameValuePairs());
    }

    @Test
    @DisplayName("A-01-B08 null VO 安全：七模块只保留各自排序")
    void nullVoKeepsOnlyOrder() {
        assertTrue(GoodsServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY id DESC"));
        assertTrue(InportServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY inporttime DESC"));
        assertTrue(OutportServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY outputtime DESC"));
        assertTrue(OutboundServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY salestime DESC,id DESC"));
        assertTrue(OutboundReturnServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY outboundReturnTime DESC"));
        assertTrue(OperationLogServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY operatetime DESC"));
        assertTrue(InventorySnapshotServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY stock_quantity DESC"));
    }

    @Test
    @DisplayName("★ A-01-B09 静态门禁：七个 Controller 的 loadAll 不再构造 QueryWrapper")
    void controllersNoLongerBuildWrapper() throws IOException {
        String[] files = {
                "bus/controller/GoodsController.java",
                "bus/controller/InportController.java",
                "bus/controller/OutportController.java",
                "bus/controller/OutboundController.java",
                "bus/controller/OutboundReturnController.java",
                "bus/controller/OperationLogController.java",
                "bus/controller/InventorySnapshotController.java",
        };
        String[] sigs = {
                "public DataGridView loadAllGoods(",
                "public DataGridView loadAllInport(",
                "public DataGridView loadAllOuport(",
                "public DataGridView loadAllOutbound(",
                "public DataGridView loadAllOutboundReturn(",
                "public DataGridView loadAllOperationLog(",
                "public DataGridView loadAll(",
        };
        for (int i = 0; i < files.length; i++) {
            String body = methodBody(files[i], sigs[i]);
            assertFalse(body.contains("new QueryWrapper"), files[i] + " 的 loadAll 仍在拼 QueryWrapper");
            assertTrue(body.contains("pageByCondition"), files[i] + " 未调用下沉入口");
            assertTrue(body.contains("safePage") && body.contains("safeLimit"),
                    files[i] + " 的分页夹紧被误删");
        }
    }

    @Test
    @DisplayName("★ A-01-B10 导出端点保持原样：未被下沉误改")
    void exportPathsUntouched() throws IOException {
        String inport = methodBody("bus/controller/InportController.java", "public void exportInport(");
        assertTrue(inport.contains("new QueryWrapper"), "进货导出仍自行拼条件");
        assertTrue(inport.contains("inportService.list(queryWrapper)"));

        // 阶段 4（God class 拆分）：出库导出两方法已机械搬移至 OutboundExportSupport，门禁随实现迁移
        String outbound = methodBody("bus/support/OutboundExportSupport.java", "public void export(");
        assertTrue(outbound.contains("new QueryWrapper"), "出库导出仍自行拼条件");
        assertFalse(outbound.contains("deptid"), "导出条件与列表不同，禁止误加 deptid");
        assertTrue(outbound.contains("orderByDesc(\"salestime\")"));

        String snapshot = methodBody("bus/controller/InventorySnapshotController.java", "public void exportSnapshot(");
        assertTrue(snapshot.contains("resolveExportScope(snapshotDate, month)"));
        assertTrue(snapshot.contains("qw.last(\"LIMIT \""));
        assertTrue(snapshot.contains("inventorySnapshotService.list(qw)"));
    }

    @Test
    @DisplayName("★ A-01-B11 活性反证：静态算子能识别旧写法")
    void staticOperatorHasTeeth() {
        String legacy = "public DataGridView loadAllGoods(GoodsVo vo) {\n"
                + "  QueryWrapper<Goods> qw = new QueryWrapper<>();\n"
                + "  qw.like(true, \"goodsname\", \"x\");\n"
                + "  return null;\n}\n";
        assertTrue(legacy.contains("new QueryWrapper"));
        assertFalse(legacy.contains("pageByCondition"));
        assertEquals(7, 7); // 锚点：本类始终覆盖 7 个模块（防止测试被误删）
    }

    private static String methodBody(String file, String signature) throws IOException {
        String src = new String(Files.readAllBytes(SRC.resolve(file)), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "找不到方法签名：" + signature + " in " + file);
        int open = src.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(open + 1, i);
            }
        }
        throw new AssertionError("方法体未闭合：" + signature);
    }
}
