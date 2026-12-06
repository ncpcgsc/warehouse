package com.sunlee.bus.ledger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.66 / H-02 阶段 1：静态门禁 —— 锁死「本版不切换导入行为」与关键实现形态。
 *
 * <p><b>为什么必须静态锁死「未切换」</b>：v1.8.66 的全部价值在于「先验证投影正确性」。
 * 若有人在本版把 {@code ExcelImportService} 接到重建引擎上，而重建的写入路径
 * 尚未经过现场历史修复验证，就等于把未验证的账本写入推到生产。
 * 这条断言把「阶段边界」变成代码事实，而不是靠记忆或口头约定。
 *
 * <p><b>防恒真</b>：每条负向断言都配「扫描器活性」断言 ——
 * 先证明扫描确实读到了文件、确实能命中已知存在的锚点，
 * 否则「0 命中」可能只是路径写错造成的假通过（本项目已踩过两次）。
 *
 * @author sunlee
 */
@DisplayName("v1.8.66 静态门禁：阶段边界与实现形态")
class LedgerRebuildV1866StaticGateTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path PROJECT_ROOT = Paths.get("..");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /** 去掉块注释与行注释，避免把 Javadoc 里的历史写法/示例当成真实代码（红线 80/89）。 */
    private static String stripComments(String src) {
        String t = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    // ===================== 活性自检 =====================

    @Test
    @DisplayName("GATE-00 扫描器活性：新增的 4 个账本类确实存在且可读")
    void scannerIsAlive() throws IOException {
        for (String rel : new String[]{
                "com/sunlee/bus/ledger/LedgerEvent.java",
                "com/sunlee/bus/ledger/LedgerReplay.java",
                "com/sunlee/bus/ledger/LedgerEventProjector.java",
                "com/sunlee/bus/ledger/LedgerPrecheckService.java",
                "com/sunlee/bus/controller/LedgerPrecheckController.java"}) {
            Path p = MAIN_JAVA.resolve(rel);
            assertTrue(Files.exists(p), "文件不存在：" + rel);
            assertTrue(read(p).length() > 500, "文件内容异常偏短：" + rel);
        }
    }

    // ===================== 阶段边界：导入未切换 =====================

    @Test
    @DisplayName("GATE-01 ★ ExcelImportService 仍走旧净额重算，未接入重建引擎（阶段边界）")
    void importStillUsesLegacyRecompute() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/service/impl/ExcelImportService.java")));

        // 活性：旧路径锚点必须还在
        assertTrue(src.contains("stockRecomputeService.recomputeStock()"),
                "活性锚点缺失：旧净额重算调用不见了，扫描对象可能已变");
        assertTrue(src.contains("stockRecomputeService.verifyLedgerIdentity()"),
                "活性锚点缺失：恒等式校验不见了");

        // 负向：不得出现任何重建引擎引用
        for (String banned : new String[]{"LedgerEventProjector", "LedgerReplay",
                "LedgerPrecheckService", "bus_custody_flow", "bus_ledger_rebuild"}) {
            assertFalse(src.contains(banned),
                    "阶段边界被破坏：ExcelImportService 出现了 " + banned
                            + "（v1.8.66 不得切换导入行为）");
        }
    }

    @Test
    @DisplayName("GATE-02 ★ 预检服务只读：不含任何 INSERT/UPDATE/DELETE 语句")
    void precheckIsReadOnly() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerPrecheckService.java")));

        // 活性：确认读的是本文件而不是空串
        assertTrue(src.contains("LedgerReplay.replay("), "活性锚点缺失：回放调用不见了");
        assertTrue(src.contains("@Transactional(readOnly = true)"),
                "预检必须显式声明只读事务");

        for (String banned : new String[]{"INSERT INTO", "UPDATE ", "DELETE FROM",
                "saveBatch", "updateBatchById", "batchUpdate", "adjustStock"}) {
            assertFalse(src.toUpperCase().contains(banned.toUpperCase()),
                    "预检必须只读：出现了写操作 " + banned);
        }
    }

    @Test
    @DisplayName("GATE-03 ★ 投影器只读：不含任何写操作")
    void projectorIsReadOnly() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        assertTrue(src.contains("SELECT id, goodsid, number, inporttime"),
                "活性锚点缺失：入库投影 SQL 不见了");

        for (String banned : new String[]{"INSERT INTO", "UPDATE ", "DELETE FROM",
                "saveBatch", "updateBatchById", "batchUpdate", "adjustStock"}) {
            assertFalse(src.toUpperCase().contains(banned.toUpperCase()),
                    "投影器必须只读：出现了写操作 " + banned);
        }
    }

    // ===================== 投影口径 =====================

    @Test
    @DisplayName("GATE-04 ★ 领料不单独计数（由其生成的出库单计数，防重复扣减）")
    void requisitionIsNotProjectedAsEvent() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        // 活性：领料相关代码确实存在（只是不产生事件）
        assertTrue(src.contains("bus_requisition"), "活性锚点缺失：领料检查不见了");

        // 负向：不得从领料明细投影事件
        assertFalse(src.contains("FROM bus_requisition_item"),
                "领料明细不得投影为事件：其确认已生成 bus_sales，再计数会重复扣减");
    }

    @Test
    @DisplayName("GATE-05 ★ 出库仓位只读 deptid，不得把 customerid 当仓位")
    void salesCustodyUsesDeptidNotCustomerid() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        // 活性：出库投影 SQL 存在
        assertTrue(src.contains("SELECT id, goodsid, number, salestime, deptid, operateperson FROM bus_sales"),
                "活性锚点缺失：出库投影 SQL 不见了");

        // 负向：出库投影 SQL 里不得出现 customerid
        int start = src.indexOf("FROM bus_sales WHERE isdelete = 0");
        assertTrue(start > 0, "未找到出库投影 SQL");
        int selectStart = src.lastIndexOf("SELECT", start);
        String salesSql = src.substring(selectStart, start);
        assertFalse(salesSql.contains("customerid"),
                "出库投影不得读取 customerid：它是业务归属而非仓位扣减字段，"
                        + "混用会重写全部部门结存");
    }

    @Test
    @DisplayName("GATE-06 ★ 盘点只用已审核单持久化的 diffnumber，不得反推")
    void stocktakingUsesPersistedDiff() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        assertTrue(src.contains("si.diffnumber"), "活性锚点缺失：未读取 diffnumber");
        assertTrue(src.contains("st.status = 2"), "只应投影已审核（status=2）的盘点单");
        assertTrue(src.contains("diffnumber 为空"),
                "已审核但 diffnumber 为空必须 fail-closed，不得用当前余额反推");
    }

    @Test
    @DisplayName("GATE-07 ★ 调拨全局变动为 0（零和转移）")
    void transferHasZeroGlobalDelta() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        int start = src.indexOf("private void projectTransfer");
        assertTrue(start > 0, "未找到 projectTransfer");
        String body = src.substring(start, src.indexOf("private void projectRequisitionWarnings", start));

        assertTrue(body.contains("globalDelta(BigDecimal.ZERO)"),
                "调拨的公司总量变动必须为 0（它是仓位间的零和转移）");
        assertTrue(body.contains(":OUT") && body.contains(":IN"),
                "调拨必须拆成调出腿与调入腿两条事件，事件键需可区分");
    }

    // ===================== fail-closed =====================

    @Test
    @DisplayName("GATE-08 ★ 三类必须阻断的场景均已实现")
    void blockersAreImplemented() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));

        for (String anchor : new String[]{
                "checkUnfinishedStocktaking", "未完结盘点单",
                "checkOrphanWatermarks", "孤儿盘点水位",
                "collectLegacyFlows", "存量库存流水",
                "rejectIfInvalid", "凭证缺少"}) {
            assertTrue(src.contains(anchor), "缺少阻断/提示实现：" + anchor);
        }
    }

    @Test
    @DisplayName("GATE-09 ★ 事件键重复必须 fail-closed，不得静默去重")
    void duplicateKeyFailsClosed() throws IOException {
        String replay = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerReplay.java")));
        assertTrue(replay.contains("事件键重复"), "回放器必须识别事件键重复");
        assertTrue(replay.contains("throw new IllegalStateException"),
                "事件键重复必须抛异常，不得静默去重（否则「少记」与「多记」不可区分）");

        String projector = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEventProjector.java")));
        assertTrue(projector.contains("seenKeys.add"),
                "投影器必须在生成事件时就检测重复键");
    }

    // ===================== RBAC =====================

    @Test
    @DisplayName("GATE-10 ★ 新端点已在 RBAC 显式声明，不依赖 fallback")
    void rbacIsExplicitlyDeclared() throws IOException {
        String rbac = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/sys/config/RbacPercodeMapping.java")));

        assertTrue(rbac.contains("\"ledger\""), "ledger 实体未纳入 PERMISSIONED_ENTITIES");
        assertTrue(rbac.contains("\"/sys/ledger\", \"ledger\""),
                "缺少 /sys/ledger 前缀映射（seg[1]=sys 推断不出实体）");
        assertTrue(rbac.contains("map.put(\"ledger\", ordered(\"precheck\", \"precheck\"))"),
                "必须显式声明 precheck→precheck，禁止依赖 deriveAction 的通用 fallback");
    }

    @Test
    @DisplayName("GATE-11 ★ 预检端点为 GET 只读，且不消费确认码")
    void precheckEndpointIsReadOnlyGet() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/controller/LedgerPrecheckController.java")));

        assertTrue(src.contains("@GetMapping(\"precheck\")"), "预检端点应为 GET");
        assertTrue(src.contains("isSuperAdmin()"), "必须校验超级管理员");
        assertFalse(src.contains("oneTimeCodeService"),
                "只读预检不得消费一次性确认码（那是破坏性操作的闸门）");
        assertFalse(src.contains("importData"), "预检不得触发导入");
    }

    // ===================== 迁移脚本 =====================

    @Test
    @DisplayName("GATE-12 ★ 迁移脚本存在、幂等、且不改存量数据")
    void migrationScriptIsIdempotent() throws IOException {
        Path sql = PROJECT_ROOT.resolve("mysql/update_v1866_ledger_rebuild.sql");
        assertTrue(Files.exists(sql), "迁移脚本不存在：" + sql.toAbsolutePath());
        String s = read(sql);

        // 幂等形态
        assertTrue(s.contains("ADD COLUMN IF NOT EXISTS"), "列变更必须幂等");
        assertTrue(s.contains("CREATE TABLE IF NOT EXISTS"), "建表必须幂等");
        assertTrue(s.contains("ADD UNIQUE KEY IF NOT EXISTS"), "索引变更必须幂等");
        assertTrue(s.contains("INSERT IGNORE INTO sys_permission"), "权限码插入必须幂等");

        // 关键对象
        for (String need : new String[]{"bus_custody_flow", "bus_ledger_rebuild",
                "event_key", "is_rebuilt", "ledger:precheck"}) {
            assertTrue(s.contains(need), "迁移脚本缺少：" + need);
        }

        // 负向：不得出现会改动存量业务数据的语句
        assertFalse(s.contains("UPDATE bus_goods"), "迁移不得改写商品余额");
        assertFalse(s.contains("DELETE FROM bus_stock_flow"), "迁移不得删除存量流水");
        assertFalse(s.contains("TRUNCATE"), "迁移不得清空任何表");
    }

    // ===================== 枚举扩展 =====================

    @Test
    @DisplayName("GATE-13 ★ TRANSFER 类型已加入枚举，且未进入期间变动排除集合")
    void transferEnumIsSafe() throws IOException {
        String enums = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/enums/StockChangeTypeEnum.java")));
        assertTrue(enums.contains("TRANSFER(\"TRANSFER\", \"部门调拨\", false)"),
                "TRANSFER 必须存在且 periodDeltaExcluded=false");

        // 期间变动排除集合必须仍只有 STOCKTAKE
        var excluded = com.sunlee.bus.enums.StockChangeTypeEnum.periodDeltaExcludedCodes();
        assertEquals(1, excluded.size(),
                "排除集合规模不得变化（当前应仅 STOCKTAKE），实际=" + excluded);
        assertTrue(excluded.contains("STOCKTAKE"));
        assertFalse(excluded.contains("TRANSFER"),
                "调拨不得进入期间变动排除集合");
    }

    // ===================== 事件构造 =====================

    @Test
    @DisplayName("GATE-14 ★ 事件构造器对必填项 fail-closed")
    void eventBuilderFailsClosed() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerEvent.java")));

        for (String need : new String[]{"eventKey 不能为空", "sourceType 不能为空",
                "sourceId 不能为空", "goodsId 不能为空", "eventTime 不能为空",
                "custodyCustomerId 不能为空"}) {
            assertTrue(src.contains(need), "缺少必填校验：" + need);
        }
        // 全部字段 final：回放过程只读
        assertTrue(count(src, "private final ") >= 9,
                "事件字段应全部 final（不可变），实际 final 字段数不足");
    }

    // ===================== 回放排序 =====================

    @Test
    @DisplayName("GATE-15 ★ 回放排序为五级确定性全序，且不修改入参")
    void replayOrderIsTotalAndNonMutating() throws IOException {
        String src = stripComments(read(MAIN_JAVA.resolve(
                "com/sunlee/bus/ledger/LedgerReplay.java")));

        assertTrue(src.contains("new ArrayList<>(events"), "回放必须先复制再排序，不得修改入参");
        for (String need : new String[]{"comparing(LedgerEvent::getEventTime)",
                "thenComparingInt", "thenComparing(LedgerEvent::getSourceId)",
                "thenComparingLong(LedgerEvent::getDetailId)",
                "thenComparing(LedgerEvent::getEventKey)"}) {
            assertTrue(src.contains(need), "排序键不完整，缺少：" + need);
        }
    }

    // ===================== 全源码扫描：不得绕过 adjustStock 写库存 =====================

    @Test
    @DisplayName("GATE-16 ★ 账本包内不得出现绕过 adjustStock 的库存写入口")
    void ledgerPackageDoesNotWriteStock() throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(MAIN_JAVA.resolve("com/sunlee/bus/ledger"))) {
            files = s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        // 活性：确实扫到了文件
        assertTrue(files.size() >= 4, "账本包文件数异常：" + files.size());

        List<String> offenders = new ArrayList<>();
        for (Path p : files) {
            String body = stripComments(read(p));
            if (body.contains("UPDATE bus_goods") || body.contains("UPDATE bus_stock")
                    || body.contains("INSERT INTO bus_stock")) {
                offenders.add(p.getFileName().toString());
            }
        }
        assertEquals(List.of(), offenders,
                "v1.8.66 账本包为只读实现，不得直接写库存表 → " + offenders);
    }
}
