package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.60 / Nit-2：{@code SaTokenConfigure} 拆分（映射表抽出）的等价性与边界回归。
 *
 * <p><b>本测试要防的三件事</b>：
 * <ol>
 *   <li><b>行为漂移</b>：{@link SaTokenConfigure#deriveRequiredPercode} 改为委派
 *       {@link RbacPercodeMapping#derive} 后，映射结果必须与拆分前逐条一致 ——
 *       鉴权映射一旦错位，会同时产生「越权」与「功能不可用」两类线上缺陷；</li>
 *   <li><b>单一真源被破坏</b>：{@code PUBLIC_PATHS} / {@code LOGIN_ONLY_PATHS} 必须仍是
 *       {@code RbacCoverageRunner} 引用的同一对象（拆分最容易犯的错就是"顺手复制一份"）；</li>
 *   <li><b>职责回流</b>：映射数据不得被塞回配置类，配置类也不得再长出 Spring 无关的映射表 ——
 *       否则本次重构在下一轮改动后即失效。</li>
 * </ol>
 *
 * <p><b>防恒真</b>：每条负向结构断言都配活性正样本（先证明扫描器确实读到了文件、
 * 且能命中已知存在的字面量），避免「路径写错 → 0 命中 → 假通过」。
 */
@DisplayName("v1.8.60 / Nit-2 SaTokenConfigure 拆分回归")
class Nit2RbacSplitV1860Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path SA_TOKEN = MAIN_JAVA.resolve("com/sunlee/sys/config/SaTokenConfigure.java");
    private static final Path MAPPING = MAIN_JAVA.resolve("com/sunlee/sys/config/RbacPercodeMapping.java");
    private static final Path RUNNER = MAIN_JAVA.resolve("com/sunlee/sys/config/RbacCoverageRunner.java");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /**
     * 得到「只剩代码」的文本：<b>先屏蔽字符串/字符字面量，再剥注释</b>。
     *
     * <p><b>为什么必须先屏蔽字面量</b>（本测试首次运行即踩到）：{@code SaTokenConfigure} 的
     * {@code PUBLIC_PATHS} 里含通配路径字面量（形如 斜杠+星号 开头的 {@code .js} / {@code .css} 项），
     * {@code addInterceptors} 里含 {@code SaRouter.match} 的全通配串 ——
     * 朴素的块注释正则会把这些<b>字符串内容</b>当成注释起点，
     * 一路吞到下一个 Javadoc 的结束符，把中间真实代码（如 {@code StpUtil.checkLogin()}）
     * 一起删掉，导致「正向断言假失败」。屏蔽字面量后，注释起点只可能来自真正的注释。
     *
     * <p>代价：位于字符串常量内的字面量被替换为空串，因此「字符串里的 SQL / 配置键」
     * 必须对原始文本断言（见各用例注释）。
     */
    private static String code(String src) {
        String masked = src.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
                .replaceAll("'(?:\\\\.|[^'\\\\])*'", "''");
        String t = masked.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    /** 代表性样本：覆盖前缀映射 / seg[1] / camelCase / 大小写 / 查询串 / 未纳白名单 / 特殊动作 */
    private static final String[][] SAMPLES = {
            {"/requisition/addRequisition", "POST"},
            {"/requisition/confirmRequisition", "POST"},
            {"/requisition/rejectRequisition", "POST"},
            {"/requisition/loadItemsBatch", "GET"},
            {"/transfer/executeTransfer", "POST"},
            {"/transfer/addTransfer", "POST"},
            {"/stocktaking/auditStocktaking", "POST"},
            {"/stocktaking/voidStocktaking", "POST"},
            {"/inventorySnapshot/generateSnapshot", "POST"},
            {"/inventorySnapshot/exportSnapshot", "GET"},
            {"/INVENTORYSNAPSHOT/generateSnapshot", "POST"},
            {"/sys/backup/list", "GET"},
            {"/sys/backup/restore", "POST"},
            {"/sys/backup/restore-plan", "POST"},
            {"/sys/backup/snapshot-delete", "POST"},
            {"/sys/backup/snapshot-delete?files=a.sql", "POST"},
            {"/sys/excel/export", "POST"},
            {"/sys/excel/import?x=1", "POST"},
            {"/sys/purge/config", "GET"},
            {"/sys/purge/execute?code=123456", "POST"},
            {"/operationLog/loadAllOperationLog", "GET"},
            {"/OperationLog/loadAllOperationLog", "POST"},
            {"/loginfo/batchDeleteLoginfo", "POST"},
            {"/outboundReturn/cancelOutboundReturn", "POST"},
            {"/OUTBOUNDRETURN/loadAllOutboundReturn", "GET"},
            {"/category/updateCategory", "POST"},
            {"/goods/importGoods?force=true", "POST"},
            {"/user/resetPwd/5", "POST"},
            {"/report/exportMonthlySummary", "GET"},
            {"/cache/syncCache", "GET"},
            {"/file/uploadFile", "POST"},
            {"/", "GET"},
    };

    @Test
    @DisplayName("★ 委派等价：SaTokenConfigure.deriveRequiredPercode 与 RbacPercodeMapping.derive 逐条一致")
    void delegateIsEquivalent() {
        SaTokenConfigure configure = new SaTokenConfigure();
        for (String[] s : SAMPLES) {
            assertEquals(RbacPercodeMapping.derive(s[0], s[1]),
                    configure.deriveRequiredPercode(s[0], s[1]),
                    "拆分后推导结果漂移：" + s[0]);
        }
    }

    @Test
    @DisplayName("★ 期望值锚定：抽样断言具体 percode，防止「两边一起错」也判等价")
    void expectedValuesAreAnchored() {
        SaTokenConfigure configure = new SaTokenConfigure();
        assertEquals("requisition:apply", configure.deriveRequiredPercode("/requisition/addRequisition", "POST"));
        assertEquals("stocktaking:adjust", configure.deriveRequiredPercode("/stocktaking/auditStocktaking", "POST"));
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/snapshot-delete", "POST"));
        assertEquals("info:view", configure.deriveRequiredPercode("/operationLog/loadAllOperationLog", "GET"));
        assertEquals("outboundReturn:cancel",
                configure.deriveRequiredPercode("/outboundReturn/cancelOutboundReturn", "POST"));
        assertEquals("report:view", configure.deriveRequiredPercode("/report/exportMonthlySummary", "GET"));
        assertNull(configure.deriveRequiredPercode("/cache/syncCache", "GET"));
        assertNull(configure.deriveRequiredPercode("/file/uploadFile", "POST"));
        // 样本表本身必须覆盖到 null 与非 null 两侧，否则「全 null 等价」也是假通过
        long nonNull = 0;
        for (String[] s : SAMPLES) {
            if (RbacPercodeMapping.derive(s[0], s[1]) != null) {
                nonNull++;
            }
        }
        assertTrue(nonNull >= 25, "样本表有效覆盖不足（nonNull=" + nonNull + "），等价性断言可能空转");
    }

    @Test
    @DisplayName("★ 单一真源未破：两处清单仍是同一对象，且条目数与内容未变")
    void singleSourceOfTruthIntact() {
        assertSame(SaTokenConfigure.PUBLIC_PATHS, RbacCoverageRunner.PUBLIC_PATH_PREFIXES,
                "公开路径清单被复制成两份，漂移风险回归");
        assertSame(SaTokenConfigure.LOGIN_ONLY_PATHS, RbacCoverageRunner.LOGIN_ONLY_PATHS,
                "登录豁免清单被复制成两份，漂移风险回归");
        assertEquals(16, SaTokenConfigure.PUBLIC_PATHS.size());
        assertEquals(2, SaTokenConfigure.LOGIN_ONLY_PATHS.size());
        assertEquals(5, SaTokenConfigure.ADMIN_ONLY_PREFIXES.size());
    }

    @Test
    @DisplayName("映射表类不可实例化（纯静态工具）")
    void mappingClassIsNotInstantiable() throws Exception {
        var ctor = RbacPercodeMapping.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        assertThrows(java.lang.reflect.InvocationTargetException.class, ctor::newInstance);
    }

    @Test
    @DisplayName("★ 职责边界：映射数据已离开配置类，且映射类不依赖 Spring / Servlet")
    void responsibilityBoundary() throws IOException {
        // 活性：两个文件都必须读得到，且能命中已知字面量
        String saRaw = read(SA_TOKEN);
        String mappingRaw = read(MAPPING);
        String sa = code(saRaw);
        String mapping = code(mappingRaw);
        assertTrue(sa.contains("implements WebMvcConfigurer"), "活性锚点缺失：SaTokenConfigure 读到的不是预期文件");
        assertTrue(mapping.contains("static final Set<String> PERMISSIONED_ENTITIES"),
                "活性锚点缺失：RbacPercodeMapping 读到的不是预期文件");

        // 负向：配置类不得再持有映射数据
        assertFalse(sa.contains("PERMISSIONED_ENTITIES = Set.of"),
                "职责回流：实体白名单又回到了 SaTokenConfigure");
        assertFalse(sa.contains("buildSpecialActions"),
                "职责回流：特殊动作表又回到了 SaTokenConfigure");
        assertFalse(sa.contains("ENTITY_CANONICAL"), "职责回流：规范名索引又回到了 SaTokenConfigure");

        // 负向：映射类必须是纯函数，不得引入 Spring / Servlet / Sa-Token 运行时
        assertFalse(mapping.contains("org.springframework"),
                "映射类引入了 Spring 依赖，破坏了「纯映射」的可单测性");
        assertFalse(mapping.contains("jakarta.servlet"), "映射类引入了 Servlet 依赖");
        assertFalse(mapping.contains("cn.dev33.satoken"), "映射类引入了 Sa-Token 运行时依赖");

        // 正向：运行时鉴权与开关仍留在配置类
        // （前两条字面量本身位于字符串常量内，只能对原始文本断言；与 V1852StaticGateTest 同惯例）
        assertTrue(saRaw.contains("${rbac.deny-by-default:true}"), "deny-by-default 开关丢失");
        assertTrue(saRaw.contains("matchesAnyPath(LOGIN_ONLY_PATHS, uri)"), "登录豁免放行判定丢失");
        assertTrue(sa.contains("StpUtil.checkLogin()"), "登录校验丢失");
    }

    @Test
    @DisplayName("★ 自检清单仍引用配置类常量（未改成自持副本）")
    void runnerStillReferencesConfigureConstants() throws IOException {
        String runner = read(RUNNER);
        assertTrue(runner.contains("static final List<String> LOGIN_ONLY_PATHS = SaTokenConfigure.LOGIN_ONLY_PATHS;"),
                "RbacCoverageRunner 应继续引用 SaTokenConfigure 的单一真源");
        assertTrue(runner.contains("SaTokenConfigure.PUBLIC_PATHS"), "公开清单引用丢失");
        assertNotNull(SaTokenConfigure.ADMIN_ONLY_PREFIXES);
    }
}
