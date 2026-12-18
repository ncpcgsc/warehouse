package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v1.8.71 / P1-2：写语义端点必须只接受 POST。
 *
 * <p><b>为什么必须改</b>：改造前全仓 197 个 {@code @RequestMapping}（不限方法）vs 2 个
 * {@code @GetMapping}，其中 69 个方法名带写语义。状态变更可被 GET 触发 ——
 * 浏览器预取、{@code <img src>}、链接分享、IM 预览抓取、日志与 Referer 泄露都可能触发写操作。
 * v1.8.64 已把 Cookie 设为 {@code SameSite=Lax}，而 Lax <b>恰好允许</b>顶层导航携带 Cookie，
 * 因此 GET 写端点的风险是被放大而非缓解。
 *
 * <p><b>为什么前端不用改</b>：改造前已核实 69 个写端点在前端<b>全部</b>用
 * {@code request.post} 调用（0 个用 get），因此后端收紧方法不会打断任何现有页面；
 * GATE-03 把这条核实固化成断言，防止以后有人在前端新写一个 GET 调写端点。
 *
 * @author sunlee
 */
@AutoConfigureMockMvc
@DisplayName("v1.8.71 门禁：写端点只接受 POST")
class WriteEndpointMethodV1871Test extends AbstractDbTest {

    private static final Path CONTROLLER_DIR = Paths.get("src/main/java/com/sunlee");
    private static final Path FRONT_SRC = Paths.get("../warehouse-front/src");

    private static final List<String> WRITE_PREFIX = List.of(
            "add", "save", "update", "delete", "remove", "execute", "audit", "reject",
            "confirm", "import", "clear", "purge", "restore", "reset", "grant", "revoke",
            "enable", "disable");

    /**
     * v1.8.84 / P2-1：<b>动词不在首位</b>的复合写端点。
     *
     * <p>前缀规则（{@link #WRITE_PREFIX}）只看方法名开头，于是这 9 个状态变更端点长期逃逸：
     * {@code batchDeleteLoginfo} / {@code batchDeleteNotice} / {@code snapshot-delete} /
     * {@code cancelOutport} / {@code cancelOutboundReturn} / {@code submitStocktaking} /
     * {@code voidStocktaking} / {@code generateSnapshot} / {@code changePassword}。
     * 它们全部是「写」，却仍接受 GET —— 而 Cookie 是 {@code SameSite=Lax}，
     * Lax <b>允许顶层导航携带 Cookie</b>，一个 {@code <a href>} / {@code window.open}
     * 即可在超管会话内触发删日志、删公告、删备份快照、作废盘点单。
     *
     * <p>改用「包含」匹配（而非再加前缀）：{@code batchDelete*}、{@code snapshot-delete}
     * 这类命名无法用前缀覆盖。已逐个核对当前 123 个方法级映射：命中本表的全部是写端点，
     * 无读端点被误伤（{@code export*}、{@code loadAll*}、{@code changeChineseToPinyin} 均不命中）。
     */
    private static final List<String> WRITE_KEYWORD = List.of(
            "delete", "cancel", "submit", "void", "generate");

    /**
     * v1.8.84 / P2-1：非标准动词的写端点，无法用关键词覆盖，逐一显式登记
     * （红线：鉴权/门禁映射不许隐式依赖推导）。
     */
    private static final Set<String> WRITE_EXACT = Set.of("changePassword");

    @Autowired
    private MockMvc mockMvc;

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /** 剥离注释（保留字符串字面量，因为映射路径就写在字符串里）。 */
    private static String stripComments(String src) {
        StringBuilder sb = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') {
                    sb.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                int stop = end < 0 ? n : end + 2;
                for (int k = i; k < stop; k++) {
                    sb.append(src.charAt(k) == '\n' ? '\n' : ' ');
                }
                i = stop;
            } else if (c == '"' || c == '\'') {
                char q = c;
                sb.append(c);
                i++;
                while (i < n && src.charAt(i) != q) {
                    if (src.charAt(i) == '\\' && i + 1 < n) {
                        sb.append(src.charAt(i));
                        i++;
                    }
                    sb.append(src.charAt(i));
                    i++;
                }
                if (i < n) {
                    sb.append(src.charAt(i));
                    i++;
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static boolean isWriteName(String name) {
        String lower = name.toLowerCase();
        for (String p : WRITE_PREFIX) {
            if (lower.startsWith(p)) {
                return true;
            }
        }
        // v1.8.84 / P2-1：复合写端点（动词不在首位）与显式登记的非标准动词
        for (String k : WRITE_KEYWORD) {
            if (lower.contains(k)) {
                return true;
            }
        }
        return WRITE_EXACT.contains(name);
    }

    private static List<Path> controllerFiles() throws IOException {
        try (Stream<Path> s = Files.walk(CONTROLLER_DIR)) {
            return s.filter(p -> p.getFileName().toString().endsWith("Controller.java"))
                    .sorted().collect(Collectors.toList());
        }
    }

    private static final Pattern CLASS_MAPPING = Pattern.compile(
            "@RequestMapping\\(\\s*\"([^\"]*)\"\\s*\\)"
                    + "(?:\\s*@[\\w.]+(?:\\([^)]*\\))?)*\\s*public\\s+(?:final\\s+)?class");
    private static final Pattern METHOD_MAPPING = Pattern.compile(
            "\n    @(RequestMapping|PostMapping|GetMapping|PutMapping|DeleteMapping)"
                    + "\\s*\\(\\s*(?:value\\s*=\\s*)?\"([^\"]+)\"([^)]*)\\)");

    /** 解析一个 Controller 的「类级前缀 + 方法级映射」清单。 */
    private static List<String[]> parseMappings(String src) {
        String masked = stripComments(src);
        List<String[]> out = new ArrayList<>();
        Matcher cm = CLASS_MAPPING.matcher(masked);
        String base = "";
        if (cm.find()) {
            base = cm.group(1);
        }
        Matcher mm = METHOD_MAPPING.matcher(masked);
        while (mm.find()) {
            String ann = mm.group(1);
            String name = mm.group(2);
            String rest = mm.group(3);
            String full = (base.isEmpty() ? "" : base) + "/" + name;
            if (!full.startsWith("/")) {
                full = "/" + full;
            }
            while (full.contains("//")) {
                full = full.replace("//", "/");
            }
            out.add(new String[]{ann, name, full, rest});
        }
        return out;
    }

    // ===================== 活性 =====================

    @Test
    @DisplayName("GATE-00 扫描器活性：确实读到 Controller 且解析出写端点")
    void scannerIsAlive() throws IOException {
        List<Path> files = controllerFiles();
        assertTrue(files.size() >= 24, "Controller 文件数异常：" + files.size());
        int write = 0;
        for (Path p : files) {
            for (String[] m : parseMappings(read(p))) {
                if (isWriteName(m[1])) {
                    write++;
                }
            }
        }
        assertTrue(write >= 60, "解析出的写端点数异常（" + write + "），正则可能已失效");
    }

    // ===================== 负向断言 =====================

    @Test
    @DisplayName("GATE-01 ★ 写语义端点不得使用不限方法的 @RequestMapping")
    void writeEndpointsMustNotUseUnrestrictedRequestMapping() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : controllerFiles()) {
            String cls = p.getFileName().toString().replace(".java", "");
            for (String[] m : parseMappings(read(p))) {
                if (!isWriteName(m[1])) {
                    continue;
                }
                if ("RequestMapping".equals(m[0]) && !m[3].contains("method")) {
                    offenders.add(cls + " " + m[2] + " -> @" + m[0]);
                }
            }
        }
        assertTrue(offenders.isEmpty(),
                "以下写端点仍接受任意 HTTP 方法（GET 可触发状态变更）：\n  "
                        + String.join("\n  ", offenders));
    }

    @Test
    @DisplayName("GATE-02 ★ 写语义端点不得是 @GetMapping")
    void writeEndpointsMustNotBeGetMapping() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : controllerFiles()) {
            String cls = p.getFileName().toString().replace(".java", "");
            for (String[] m : parseMappings(read(p))) {
                if (isWriteName(m[1]) && "GetMapping".equals(m[0])) {
                    offenders.add(cls + " " + m[2]);
                }
            }
        }
        assertTrue(offenders.isEmpty(), "以下写端点被声明为 GET：\n  " + String.join("\n  ", offenders));
    }

    @Test
    @DisplayName("GATE-03 ★ 前端调用写端点的 HTTP 方法必须在后端允许集合内（前后端必须对齐）")
    void frontendCallsWriteEndpointsWithAllowedMethod() throws IOException {
        Map<String, Set<String>> allowed = new LinkedHashMap<>();
        for (Path p : controllerFiles()) {
            for (String[] m : parseMappings(read(p))) {
                if (isWriteName(m[1])) {
                    allowed.put(normalizePath(m[2]), allowedMethods(m[0], m[3]));
                }
            }
        }
        assertFalse(allowed.isEmpty(), "未解析出任何写端点，路径集合为空");

        List<String> offenders = new ArrayList<>();
        List<Path> frontFiles = new ArrayList<>();
        try (Stream<Path> s = Files.walk(FRONT_SRC)) {
            s.filter(p -> {
                String f = p.getFileName().toString();
                return f.endsWith(".ts") || f.endsWith(".vue");
            }).forEach(frontFiles::add);
        }
        assertTrue(frontFiles.size() >= 50, "前端源文件数异常：" + frontFiles.size());

        Pattern call = Pattern.compile("request\\s*\\.\\s*(get|post|put|delete)\\s*\\(\\s*[`'\"]([^`'\"]*)");
        int checked = 0;
        for (Path p : frontFiles) {
            String src = read(p);
            Matcher m = call.matcher(src);
            while (m.find()) {
                String method = m.group(1).toUpperCase();
                String url = normalizePath(m.group(2).split("\\?")[0]);
                Set<String> ok = allowed.get(url);
                if (ok == null) {
                    continue;
                }
                checked++;
                if (!ok.contains(method)) {
                    offenders.add(p.getFileName() + " -> request." + m.group(1)
                            + "(\"" + m.group(2) + "\")，后端仅允许 " + ok);
                }
            }
        }
        assertTrue(checked >= 60,
                "前端对写端点的调用命中数异常（" + checked + "），路径归一化可能已失效");
        assertTrue(offenders.isEmpty(),
                "前端调用方法不在后端允许集合内（会 405）：\n  " + String.join("\n  ", offenders));
    }

    /** 由注解类型与附加属性推出该端点允许的 HTTP 方法集合。 */
    private static Set<String> allowedMethods(String annotation, String rest) {
        switch (annotation) {
            case "PostMapping":
                return Set.of("POST");
            case "GetMapping":
                return Set.of("GET");
            case "PutMapping":
                return Set.of("PUT");
            case "DeleteMapping":
                return Set.of("DELETE");
            default:
                break;
        }
        Set<String> set = new LinkedHashSet<>();
        Matcher m = Pattern.compile("RequestMethod\\.(\\w+)").matcher(rest);
        while (m.find()) {
            set.add(m.group(1).toUpperCase());
        }
        if (set.isEmpty()) {
            // 未限定方法：保守按「全允许」处理（这类写端点由 GATE-01 单独拦截）
            set.addAll(List.of("GET", "POST", "PUT", "DELETE"));
        }
        return set;
    }

    /** 把路径参数统一成 {}，便于后端 {id} 与前端 ${id} 对齐比较。 */
    private static String normalizePath(String raw) {
        String s = raw.trim();
        s = s.replaceAll("\\$\\{[^}]*}", "{}");
        s = s.replaceAll("\\{[^}]*}", "{}");
        while (s.contains("//")) {
            s = s.replace("//", "/");
        }
        if (!s.startsWith("/")) {
            s = "/" + s;
        }
        if (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // ===================== 检测器自检 =====================

    @Test
    @DisplayName("GATE-04 检测器自检：坏样本必须被报出（否则 GATE-01/02 恒真）")
    void detectorSelfTest() {
        String bad = "@RestController\n"
                + "@RequestMapping(\"/demo\")\n"
                + "public class DemoController {\n"
                + "    @RequestMapping(\"addDemo\")\n"
                + "    public ResultObj addDemo() { return null; }\n"
                + "    @GetMapping(\"deleteDemo\")\n"
                + "    public ResultObj deleteDemo() { return null; }\n"
                + "    @RequestMapping(\"loadAllDemo\")\n"
                + "    public DataGridView loadAllDemo() { return null; }\n"
                + "    @RequestMapping(value = \"updateDemo\", method = RequestMethod.PUT)\n"
                + "    public ResultObj updateDemo() { return null; }\n"
                // v1.8.84 / P2-1：历史上逃过前缀规则的复合写端点形态，必须同样被报出，
                // 否则新增的 WRITE_KEYWORD / WRITE_EXACT 规则就是空转（红线：检测器不许空转）。
                + "    @RequestMapping(\"batchDeleteDemo\")\n"
                + "    public ResultObj batchDeleteDemo() { return null; }\n"
                + "    @RequestMapping(\"cancelDemo\")\n"
                + "    public ResultObj cancelDemo() { return null; }\n"
                + "    @RequestMapping(\"changePassword\")\n"
                + "    public ResultObj changePassword() { return null; }\n"
                + "}\n";
        List<String[]> ms = parseMappings(bad);
        assertEquals(7, ms.size(), "应解析出 7 个方法级映射，实际 " + ms.size());
        assertEquals("/demo/addDemo", ms.get(0)[2], "类级前缀拼接错误");
        assertEquals("RequestMapping", ms.get(0)[0]);

        long unrestrictedWrite = ms.stream()
                .filter(m -> isWriteName(m[1]))
                .filter(m -> "RequestMapping".equals(m[0]) && !m[3].contains("method"))
                .count();
        assertEquals(4, unrestrictedWrite,
                "应报出 addDemo / batchDeleteDemo / cancelDemo / changePassword 四处不限方法的写端点");
        long getWrite = ms.stream()
                .filter(m -> isWriteName(m[1]) && "GetMapping".equals(m[0]))
                .count();
        assertEquals(1, getWrite, "应报出 deleteDemo 一处 GET 写端点");
    }

    // ===================== HTTP 层实测 =====================

    @Test
    @DisplayName("T-01 ★ 写端点拒绝 GET：盘点审核 GET → 405（盘点是唯一审核调账入口）")
    void stocktakingAuditRejectsGet() throws Exception {
        mockMvc.perform(get("/stocktaking/auditStocktaking").param("id", "1"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("T-02 ★ 写端点拒绝 GET：商品删除 GET → 405")
    void goodsDeleteRejectsGet() throws Exception {
        mockMvc.perform(get("/goods/deleteGoods").param("id", "1"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("T-03 ★ 写端点拒绝 GET：调拨执行 GET → 405")
    void transferExecuteRejectsGet() throws Exception {
        mockMvc.perform(get("/transfer/executeTransfer").param("id", "1"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("T-04 ★ 读端点仍接受 GET（证明收紧没有误伤读接口）")
    void readEndpointsStillAcceptGet() throws Exception {
        // 读端点匿名仍应 401（拦截器生效），而不是 405
        mockMvc.perform(get("/stocktaking/loadAllStocktaking"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-05 ★ 复合写端点拒绝 GET：批量删日志 GET → 405（v1.8.84 补漏）")
    void batchDeleteLoginfoRejectsGet() throws Exception {
        mockMvc.perform(get("/loginfo/batchDeleteLoginfo").param("ids", "1"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("T-06 ★ 复合写端点拒绝 GET：整理备份快照 GET → 405（v1.8.84 补漏）")
    void snapshotDeleteRejectsGet() throws Exception {
        mockMvc.perform(get("/sys/backup/snapshot-delete").param("files", "x.sql"))
                .andExpect(status().isMethodNotAllowed());
    }
}
