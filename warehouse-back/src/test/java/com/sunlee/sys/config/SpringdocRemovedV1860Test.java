package com.sunlee.sys.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * v1.8.60 / DEP-01：springdoc-openapi（Swagger）移除 的防回归门禁。
 *
 * <p><b>背景</b>：全项目 27 个 Controller 中只有 {@code CustomerController} 留有 3 个
 * {@code io.swagger} 注解，接口文档实际不可用；依赖本身约 2 MB 且带来启动期扫描开销。
 * 用户决定移除。
 *
 * <p><b>移除范围</b>：pom 依赖、{@code Swagger2AutoConfiguration} 配置类、
 * {@code CustomerController} 的 import 与注解。
 *
 * <p><b>故意不动的部分（关键）</b>：{@code SaTokenConfigure.ADMIN_ONLY_PREFIXES} 与
 * {@code RbacCoverageRunner} 中的 {@code /swagger-ui}、{@code /v3/api-docs}、
 * {@code /swagger-resources} 登记<b>保留</b>。理由：
 * <ol>
 *   <li>纯字符串、零依赖，移除依赖后这些路径只返回 404，登记无任何副作用；</li>
 *   <li>作为纵深防线 —— 若将来重新引入任何 API 文档面，默认仍受 admin-only 约束，
 *       不会重演 v1.8.49 T4 的 fail-open 漏网；</li>
 *   <li>既有 3 个测试类（{@code RbacCoverageRunnerTest} / {@code RbacStaticGateErr01Test} /
 *       {@code SaTokenConfigurePercodeTest}）断言这些路径必须命中 admin-only，
 *       删除登记会同时打挂这 3 个类。</li>
 * </ol>
 *
 * <p><b>注意</b>：{@code SaTokenConfigure} 的 Javadoc 与 {@code ADMIN_ONLY_PREFIXES}
 * 注释里仍会字面出现 {@code swagger} 字样（说明历史修复），因此「源码不得出现 swagger」
 * 这类断言只针对 {@code io.swagger} 包名与注解类型，<b>不</b>针对裸字符串 swagger。
 */
class SpringdocRemovedV1860Test {

    private static final String POM = "warehouse-back/pom.xml";
    private static final String MAIN_JAVA = "warehouse-back/src/main/java";
    private static final String TEST_JAVA = "warehouse-back/src/test/java";
    private static final String SWAGGER_CONFIG_CLASS =
            "warehouse-back/src/main/java/com/sunlee/sys/config/Swagger2AutoConfiguration.java";
    private static final String SA_TOKEN =
            "warehouse-back/src/main/java/com/sunlee/sys/config/SaTokenConfigure.java";
    private static final String RBAC_RUNNER =
            "warehouse-back/src/main/java/com/sunlee/sys/config/RbacCoverageRunner.java";

    /** 定位仓库根：自 user.dir 逐级向上，直到同时存在 start.bat 与 warehouse-back。 */
    private static Path repoRoot() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            if (Files.isRegularFile(cur.resolve("start.bat"))
                    && Files.isDirectory(cur.resolve("warehouse-back"))) {
                return cur;
            }
            cur = cur.getParent();
        }
        fail("未定位到仓库根（需同时含 start.bat 与 warehouse-back），user.dir="
                + System.getProperty("user.dir"));
        return null;
    }

    private static String read(Path p) {
        assertTrue(Files.isRegularFile(p), "文件不存在：" + p);
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + p, e);
        }
    }

    /** 递归收集 .java 文件。 */
    private static List<Path> javaFiles(Path root) {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            s.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java")).forEach(out::add);
        } catch (IOException e) {
            throw new IllegalStateException("遍历失败：" + root, e);
        }
        assertFalse(out.isEmpty(), "未找到任何 .java：" + root);
        return out;
    }

    /** 剥掉 XML 注释，避免把 pom 里解释性说明中出现的 artifactId 字面量当成真实依赖。 */
    private static String stripXmlComments(String xml) {
        return xml.replaceAll("(?s)<!--.*?-->", "");
    }

    // ---------- 1. pom 不再声明 springdoc ----------

    @Test
    void pom_should_not_declare_springdoc() {
        String pom = stripXmlComments(read(repoRoot().resolve(POM)));

        assertFalse(pom.contains("org.springdoc"),
                "pom 又声明了 springdoc groupId —— 依赖被加回来了");
        assertFalse(pom.contains("springdoc-openapi-starter-webmvc-ui"),
                "pom 又声明了 springdoc-openapi-starter-webmvc-ui");
        assertFalse(pom.contains("swagger-ui"),
                "pom 出现了 swagger-ui 相关 artifactId");

        // 活性锚点：确认读到的确实是当前 pom，而不是空文件或历史副本
        assertTrue(pom.contains("spring-boot-starter-web"),
                "活性锚点缺失：pom 里没有 spring-boot-starter-web，读到的可能不是当前 pom");
        assertTrue(pom.contains("<artifactId>warehouse</artifactId>"),
                "活性锚点缺失：pom 里没有本工程 artifactId");
    }

    // ---------- 2. 配置类已删除 ----------

    @Test
    void swagger_auto_configuration_class_should_be_deleted() {
        Path p = repoRoot().resolve(SWAGGER_CONFIG_CLASS);
        assertFalse(Files.exists(p),
                "Swagger2AutoConfiguration 又出现了 —— 它 import io.swagger.v3.oas.models.OpenAPI，"
                        + "依赖已移除时会导致编译失败，必须一并删除");
    }

    // ---------- 3. 主源码零 io.swagger 引用 ----------

    @Test
    void main_sources_should_not_import_io_swagger() {
        Path root = repoRoot().resolve(MAIN_JAVA);
        List<String> hits = new ArrayList<>();
        for (Path f : javaFiles(root)) {
            String src = read(f);
            if (src.contains("io.swagger")) {
                hits.add(repoRoot().relativize(f).toString().replace('\\', '/'));
            }
        }
        assertTrue(hits.isEmpty(),
                "主源码仍引用 io.swagger（依赖已移除，会编译失败）：" + hits);
    }

    @Test
    void main_sources_should_not_use_swagger_annotations() {
        Path root = repoRoot().resolve(MAIN_JAVA);
        List<String> hits = new ArrayList<>();
        for (Path f : javaFiles(root)) {
            String src = read(f);
            for (String ann : new String[]{"@Operation(", "@Parameters(", "@Parameter("}) {
                if (src.contains(ann)) {
                    hits.add(repoRoot().relativize(f).toString().replace('\\', '/') + " → " + ann);
                }
            }
        }
        assertTrue(hits.isEmpty(), "主源码仍残留 swagger 注解：" + hits);
    }

    @Test
    void customer_controller_should_keep_delete_endpoint_after_annotation_removal() {
        // 回归防护：删注解时若误删了 @RequestMapping，deleteCustomer 端点会消失，
        // 而 RBAC 覆盖率门禁（按路径登记）会在启动期才暴露 —— 这里提前拦住。
        Path p = repoRoot().resolve(
                "warehouse-back/src/main/java/com/sunlee/bus/controller/CustomerController.java");
        String src = read(p);
        assertTrue(src.contains("@RequestMapping(value = \"deleteCustomer\",method = RequestMethod.DELETE)"),
                "deleteCustomer 的 @RequestMapping 丢失 —— 删注解时误伤了映射声明");
        assertTrue(src.contains("public ResultObj deleteCustomer(Integer id)"),
                "deleteCustomer 方法签名丢失");
        assertFalse(src.contains("io.swagger"),
                "CustomerController 仍 import io.swagger");
    }

    // ---------- 4. admin-only 登记必须保留（纵深，故意不删） ----------

    @Test
    void admin_only_prefixes_should_still_cover_swagger_paths() {
        String sa = read(repoRoot().resolve(SA_TOKEN));
        for (String path : new String[]{"/swagger-ui", "/v3/api-docs", "/swagger-resources"}) {
            assertTrue(sa.contains("\"" + path + "\""),
                    "ADMIN_ONLY_PREFIXES 丢失了 " + path
                            + " —— 该登记是纵深防线，且 RbacCoverageRunnerTest / "
                            + "RbacStaticGateErr01Test / SaTokenConfigurePercodeTest 都在断言它");
        }
        assertTrue(sa.contains("\"/druid\""), "ADMIN_ONLY_PREFIXES 丢失了 /druid");
    }

    @Test
    void rbac_coverage_runner_should_still_bucket_swagger_paths() {
        String runner = read(repoRoot().resolve(RBAC_RUNNER));
        for (String path : new String[]{"/swagger-ui", "/v3/api-docs", "/swagger-resources"}) {
            assertTrue(runner.contains("\"" + path + "\""),
                    "RbacCoverageRunner 的管理限定桶丢失了 " + path);
        }
    }

    // ---------- 5. 测试源码也不得反向引入 swagger ----------

    @Test
    void test_sources_should_not_import_io_swagger() {
        Path root = repoRoot().resolve(TEST_JAVA);
        List<String> hits = new ArrayList<>();
        int selfSkipped = 0;
        for (Path f : javaFiles(root)) {
            // 本类必然字面包含 "import io.swagger"（就是这条断言的探针文本），
            // 朴素扫描会自指命中。跳过自身，并用下面的反向断言保证「只跳过自己」。
            if (f.getFileName().toString().equals("SpringdocRemovedV1860Test.java")) {
                selfSkipped++;
                continue;
            }
            String src = read(f);
            if (src.contains("import io.swagger")) {
                hits.add(repoRoot().relativize(f).toString().replace('\\', '/'));
            }
        }
        assertTrue(hits.isEmpty(),
                "测试源码 import io.swagger（依赖已移除，会编译失败）：" + hits);
        // 反向断言：跳过逻辑必须精确命中 1 个文件，不能被改成「跳过整个 config 包」之类
        // 悄悄放宽闸门（放宽后本测试会变成恒真）。
        assertTrue(selfSkipped == 1, "自身跳过计数异常，闸门可能被放宽：" + selfSkipped);
        // 且确实扫到了大量文件（不是空目录）
        assertTrue(javaFiles(root).size() > 50,
                "测试源码文件数异常偏少，扫描可能没生效：" + javaFiles(root).size());
    }
}
