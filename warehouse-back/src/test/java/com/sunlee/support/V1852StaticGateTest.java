package com.sunlee.support;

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
 * v1.8.52 静态门禁（P2+P3 修复的防回归网）。
 *
 * <p><b>为什么用静态断言而不是行为断言</b>：本轮修复中有几项的正确形态是
 * 「源码里本来就不该出现某种写法」，用运行时构造场景反而更脆弱：
 * <ul>
 *   <li>Q-02：索引失效来自 WHERE 里的函数包裹——只要 SQL 文本不再这么写，问题就不存在；</li>
 *   <li>Q-01：N+1 来自「循环里调单条查询」——只要循环体不再出现该调用，问题就不存在；</li>
 *   <li>T-02：{@code LocalDate.now()} 的数量是结构性指标，只能全量扫描；</li>
 *   <li>A-01：{@code sys → bus} 的反向依赖是包级结构指标。</li>
 * </ul>
 *
 * <p><b>防恒真</b>：每条负向断言都配一条「扫描器活性」断言（先证明这个扫描确实
 * 在读文件、确实能命中已知存在的样本），否则「0 命中」可能只是路径写错导致的假通过。
 * 这是本项目 v1.8.50/v1.8.51 两轮踩过的坑（报告 KPI 与正文不自洽、门禁扫描 0 条却输出 OK）。
 */
@DisplayName("v1.8.52 静态门禁：P2+P3 修复形态")
class V1852StaticGateTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path MAIN_RES = Paths.get("src/main/resources");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    private static List<Path> allJava() throws IOException {
        try (Stream<Path> s = Files.walk(MAIN_JAVA)) {
            return s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    /** 去掉块注释、行注释与 XML 注释，避免把注释里的示例/历史写法当成真实代码 */
    private static String stripComments(String src) {
        String t = src.replaceAll("(?s)<!--.*?-->", "");
        t = t.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    // ============ 活性自检：保证后面所有扫描不是扫描空气 ============

    @Test
    @DisplayName("GATE-00 扫描器活性：源码树可读且规模合理（防路径写错导致全绿假象）")
    void scannerIsAlive() throws IOException {
        List<Path> files = allJava();
        assertTrue(files.size() > 150,
                "主源码文件数异常（" + files.size() + "）：扫描路径可能不对，后续断言全部无效");
        Path controller = MAIN_JAVA.resolve("com/sunlee/bus/controller/RequisitionController.java");
        assertTrue(Files.exists(controller), "已知存在的文件读不到，扫描路径不可信");
        // 反向活性：确认能命中一个必然存在的字面量
        assertTrue(read(controller).contains("loadItemsBatch"), "活性锚点未命中");
    }

    // ============ Q-02：库存快照 sargable ============

    @Test
    @DisplayName("GATE-Q02 快照月度筛选不再用 LEFT() 包裹索引列，已改半开区间")
    void inventorySnapshotIsSargable() throws IOException {
        Path xml = MAIN_RES.resolve("mapper/bus/InventorySnapshotMapper.xml");
        String raw = read(xml);
        // 必须先剥注释：本文件头部把「原写法 LEFT(snapshot_date, 7) = #{month}」
        // 作为修复说明写在 XML 注释里，直接扫原文会把说明文字误判为回归。
        String sql = stripComments(raw);

        // 活性：SELECT 列表里的投影写法必须还在（否则说明整个 select 被改坏了）
        assertTrue(sql.contains("LEFT(snapshot_date, 7)                                 AS month"),
                "投影列 LEFT(...) AS month 应保留（它不影响索引）");
        // 活性反证：注释里那段历史写法确实存在过，说明剥离动作是必要的、不是空转
        assertTrue(raw.contains("LEFT(snapshot_date, 7) = #{month}"),
                "注释里的历史写法样本消失，说明本门禁的剥离逻辑失去了对照物，需重新校准");

        // 负向：WHERE 分支不得再出现函数包裹索引列
        assertFalse(sql.contains("LEFT(snapshot_date, 7) = #{month}"),
                "Q-02 回归：LEFT(snapshot_date,7)=#{month} 会让 idx_snapshot_date 失效");

        // 正向：必须存在半开区间形态
        assertTrue(sql.contains("snapshot_date &gt;= CONCAT(#{month}, '-01')"),
                "缺少下界条件");
        assertTrue(sql.contains("DATE_ADD(CONCAT(#{month}, '-01'), INTERVAL 1 MONTH)"),
                "缺少上界条件（半开区间右端）");
    }

    // ============ Q-01：领料批量取明细不再是服务端 N+1 ============

    @Test
    @DisplayName("GATE-Q01 领料批量接口不再在循环内逐单查询")
    void requisitionBatchIsNotNPlusOne() throws IOException {
        String src = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/controller/RequisitionController.java")));

        // 活性：批量接口本身必须还在
        assertTrue(src.contains("loadItemsBatch"), "活性锚点缺失");

        // 负向：循环体内不得再出现「逐单调 loadItems(id)」
        Pattern p = Pattern.compile("map\\.put\\(\\s*id\\s*,\\s*requisitionService\\.loadItems\\s*\\(");
        assertFalse(p.matcher(src).find(),
                "Q-01 回归：Controller 又在循环里逐单调 loadItems，N 单产生 2N+ 次查询");

        // 正向：应委派给 Service 的批量方法
        assertTrue(src.contains("requisitionService.loadItemsBatch(validIds)"),
                "应委派 loadItemsBatch(validIds)");
    }

    @Test
    @DisplayName("GATE-Q01b Service 批量方法固定 2 次查询：一次 IN + 一次 listByIds")
    void requisitionBatchServiceUsesTwoQueries() throws IOException {
        String src = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/service/impl/RequisitionServiceImpl.java")));
        int start = src.indexOf("loadItemsBatch(");
        assertTrue(start > 0, "未找到 loadItemsBatch 实现");
        int end = src.indexOf("private void fillGoodsInfo", start);
        assertTrue(end > start, "未找到 fillGoodsInfo 边界");
        String body = src.substring(start, end);

        assertTrue(body.contains(".in(\"requisitionid\""), "批量路径应使用 IN 查询");
        assertFalse(body.contains(".eq(\"requisitionid\""),
                "Q-01 回归：批量路径里出现 eq(requisitionid) 说明又逐单查了");
        // 商品回填只应发生在 fillGoodsInfo 内一次（listByIds 不出现 2 次以上）
        String whole = src.substring(start, src.indexOf("private void fillGoodsInfo", start) );
        assertEquals(0, countOccurrences(whole, "listByIds("),
                "批量方法体内不应直接调 listByIds（应统一交给 fillGoodsInfo，只调一次）");
        assertTrue(src.contains("goodsService.listByIds(gids)"),
                "fillGoodsInfo 应使用 listByIds 一次性回填");
    }

    private static int countOccurrences(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    // ============ E-02：转换器收敛 ============

    @Test
    @DisplayName("GATE-E02 四套私有转换器已删除，统一走 SqlRowReader")
    void convertersAreConsolidated() throws IOException {
        String[] banned = {"private static Integer toInteger(", "private static BigDecimal toDecimal(",
                "private static long toLong(", "private static Integer intValue("};
        List<String> hits = new ArrayList<>();
        int scanned = 0;
        for (Path p : allJava()) {
            String body = stripComments(read(p));
            scanned++;
            for (String b : banned) {
                if (body.contains(b)) {
                    hits.add(p.getFileName() + " :: " + b);
                }
            }
        }
        // 活性：确实扫了全部源码
        assertTrue(scanned > 150, "扫描文件数异常：" + scanned);
        assertEquals(List.of(), hits, "E-02 回归：仍存在重复的私有转换器实现 → " + hits);

        // 正向：SqlRowReader 必须有值级方法
        String reader = read(MAIN_JAVA.resolve("com/sunlee/sys/common/SqlRowReader.java"));
        for (String m : new String[]{"decimalOf(", "decimalOrNull(", "integerOrNull(", "integerOf(", "longOf("}) {
            assertTrue(reader.contains(m), "SqlRowReader 缺少值级方法 " + m);
        }
    }

    // ============ T-02：时间源统一走 Clock ============

    @Test
    @DisplayName("GATE-T02 主源码不再直接调用 LocalDate.now() / LocalDateTime.now()")
    void timeSourceIsInjected() throws IOException {
        Pattern p = Pattern.compile("LocalDate(Time)?\\.now\\(\\s*\\)");
        List<String> offenders = new ArrayList<>();
        for (Path path : allJava()) {
            String body = stripComments(read(path));
            Matcher m = p.matcher(body);
            if (m.find()) {
                offenders.add(path.getFileName().toString());
            }
        }
        assertEquals(List.of(), offenders,
                "T-02 回归：以下文件仍直连系统时钟（应改为 now(clock)）→ " + offenders);

        // 活性：Clock Bean 与至少一处 now(clock) 必须存在
        assertTrue(read(MAIN_JAVA.resolve("com/sunlee/sys/config/ClockConfig.java")).contains("public Clock systemClock()"),
                "缺少 Clock Bean");
        assertTrue(read(MAIN_JAVA.resolve("com/sunlee/bus/config/InventorySnapshotScheduler.java"))
                        .contains("LocalDate.now(clock)"),
                "月末快照调度应使用注入的 clock");
    }

    // ============ A-01：sys → bus 反向依赖收敛 ============

    @Test
    @DisplayName("GATE-A01 sys 域仅 DataExcelService 一个登记例外反向引用 bus")
    void sysToBusDependencyIsSingleRegisteredException() throws IOException {
        Path sysRoot = MAIN_JAVA.resolve("com/sunlee/sys");
        Pattern imp = Pattern.compile("(?m)^import\\s+(com\\.sunlee\\.bus\\.[\\w.]+);");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> s = Files.walk(sysRoot)) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).collect(Collectors.toList())) {
                Matcher m = imp.matcher(read(p));
                if (m.find()) {
                    offenders.add(p.getFileName().toString());
                }
            }
        }
        // 活性：扫描目录必须真的有文件
        try (Stream<Path> s = Files.walk(sysRoot)) {
            assertTrue(s.filter(x -> x.toString().endsWith(".java")).count() > 40,
                    "sys 域文件数异常，扫描路径不可信");
        }
        assertEquals(List.of("DataExcelService.java"), offenders,
                "A-01 回归：sys 域出现新的反向依赖 → " + offenders
                        + "（若确属必要，请在此登记并说明理由）");
    }

    // ============ E-01：deny-by-default 与清单单一真源 ============

    @Test
    @DisplayName("GATE-E01 运行时 deny-by-default 已生效且清单为单一真源")
    void rbacDenyByDefault() throws IOException {
        String sa = read(MAIN_JAVA.resolve("com/sunlee/sys/config/SaTokenConfigure.java"));
        assertTrue(sa.contains("${rbac.deny-by-default:true}"),
                "缺少 deny-by-default 开关（默认应为 true）");
        // v1.8.64 / ERR-02：权限拒绝改用 ForbiddenException（→ HTTP 403），
        // 不得再退回 BusinessException（→ HTTP 200，前端无法按状态码识别越权）。
        assertTrue(sa.contains("throw new ForbiddenException(\"权限不足：该接口未纳入 RBAC 权限登记"),
                "未登记端点应被拒绝，且必须抛 ForbiddenException（403 语义）");
        assertFalse(sa.contains("throw new BusinessException(\"权限不足"),
                "权限不足不得退回 BusinessException —— 会重新变回 HTTP 200 且前端无法识别");
        assertTrue(sa.contains("static final List<String> LOGIN_ONLY_PATHS"),
                "LOGIN_ONLY_PATHS 应在 SaTokenConfigure 中作为单一真源");
        assertTrue(sa.contains("matchesAnyPath(LOGIN_ONLY_PATHS, uri)"),
                "运行时必须显式放行登录豁免清单，否则会误拒 file 工具端点");

        String runner = read(MAIN_JAVA.resolve("com/sunlee/sys/config/RbacCoverageRunner.java"));
        assertTrue(runner.contains("static final List<String> LOGIN_ONLY_PATHS = SaTokenConfigure.LOGIN_ONLY_PATHS;"),
                "RbacCoverageRunner 应引用同一声明，不得自定义副本");

        String yml = read(MAIN_RES.resolve("application.yml"));
        assertTrue(yml.contains("deny-by-default: true"), "生产配置应显式打开 deny-by-default");
        assertTrue(yml.contains("include: health,metrics"),
                "actuator 只应暴露 health/metrics，禁止通配");
        assertFalse(yml.contains("include: '*'") || yml.contains("include: \"*\""),
                "禁止暴露全部 actuator 端点");
    }

    // ============ A-02：Controller 不得直连 Mapper ============

    @Test
    @DisplayName("GATE-A02 全部 Controller 不再注入 Mapper（含全限定写法）")
    void controllersDoNotInjectMapper() throws IOException {
        Pattern p = Pattern.compile("private\\s+(?:final\\s+)?[\\w.]*Mapper\\s+\\w+\\s*;");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> s = Files.walk(MAIN_JAVA.resolve("com/sunlee"))) {
            for (Path path : s.filter(x -> x.toString().endsWith("Controller.java")).collect(Collectors.toList())) {
                Matcher m = p.matcher(stripComments(read(path)));
                if (m.find()) {
                    offenders.add(path.getFileName().toString());
                }
            }
        }
        assertEquals(List.of(), offenders,
                "A-02 回归：Controller 直接注入 Mapper（应经 Service/Support）→ " + offenders);
    }

    // ============ C-02：多商品循环必须按 goodsId 升序 ============

    @Test
    @DisplayName("GATE-C02 三处多商品 adjustStock 循环均已按 goodsId 排序")
    void multiGoodsLoopsAreSorted() throws IOException {
        String inport = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/service/impl/InportServiceImpl.java")));
        assertTrue(inport.contains("netEntries.sort(Map.Entry.comparingByKey())"),
                "入库导入清空的净额冲销应按 goodsId 升序取锁");

        String outbound = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/service/impl/OutboundServiceImpl.java")));
        assertTrue(outbound.contains("netEntries.sort(Comparator"),
                "出库导入清空的净额冲销应按 goodsId 升序取锁");

        String stocktaking = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/service/impl/StocktakingServiceImpl.java")));
        assertTrue(stocktaking.contains("Comparator.comparing(StocktakingItem::getGoodsid"),
                "盘点审核应按 goodsId 升序取锁");

        String transfer = stripComments(read(
                MAIN_JAVA.resolve("com/sunlee/bus/service/impl/TransferServiceImpl.java")));
        assertTrue(transfer.contains("Comparator.comparing(TransferItem::getGoodsid"),
                "调拨执行应按 goodsId 升序取锁（v1.8.51 已落地，v1.8.52 契约化后不得回退）");
    }

    // ============ C-01：整笔重放注解落在多行写入口 ============

    @Test
    @DisplayName("GATE-C01 多行库存写入口已标注 @DeadlockRetry")
    void writeEntryPointsAreAnnotated() throws IOException {
        // v1.8.53 / C-02：批量入库、批量出库各补一处整笔重放，期望值 4→5 / 5→6。
        String[][] expect = {
                {"InportServiceImpl.java", "5"},
                {"OutboundServiceImpl.java", "6"},
                {"TransferServiceImpl.java", "1"},
                {"StocktakingServiceImpl.java", "1"},
                {"RequisitionServiceImpl.java", "1"},
        };
        for (String[] e : expect) {
            String body = stripComments(read(
                    MAIN_JAVA.resolve("com/sunlee/bus/service/impl/" + e[0])));
            int n = countOccurrences(body, "@DeadlockRetry");
            assertEquals(Integer.parseInt(e[1]), n,
                    "C-01 回归：" + e[0] + " 的 @DeadlockRetry 标注数应为 " + e[1] + "，实际 " + n);
        }
        // 切面必须排在事务之外，否则「整笔重放」不成立
        String aspect = read(MAIN_JAVA.resolve("com/sunlee/bus/support/DeadlockRetryAspect.java"));
        assertTrue(aspect.contains("Ordered.LOWEST_PRECEDENCE - 100"),
                "切面顺序必须早于 TransactionInterceptor，否则重放发生在未回滚的事务内");
        assertTrue(aspect.contains("isActualTransactionActive()"),
                "缺少嵌套事务保护：已有事务时不得假装重放");
    }
}
