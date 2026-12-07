package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

/**
 * v1.8.70 / P1-1：静态门禁 —— Controller 不得再用 {@code catch (Exception)} 吞掉真实错误。
 *
 * <p><b>为什么必须禁</b>：改造前 24 个 Controller 共 <b>75</b> 处 {@code catch (Exception e)}
 * （按 catch 出现次数计；按行 grep 会把 Javadoc 里的历史写法也算进去，得到 81），
 * 其中绝大多数形如 {@code log.error("操作XX失败", e); return ResultObj.ADD_ERROR;}。
 * 这类样板有三个后果：
 * <ol>
 *   <li>真实原因被丢弃，用户只看到「添加失败」，排障退化为靠时间猜接口；</li>
 *   <li>{@code IllegalArgumentException} / {@code IllegalStateException} 在这些接口上
 *       永远到不了 {@code GlobalExceptionHandler#handleIllegalArgumentOrState}，
 *       v1.8.48 E3 修好的「输入错 vs 系统坏」语义在这些接口上失效；</li>
 *   <li>兜底 handler 的 {@code requestContext()}（方法 + URI + 查询串 + 操作人）
 *       完全不会执行，日志里没有 URI 也没有操作人。</li>
 * </ol>
 *
 * <p><b>白名单不是万能豁免</b>：白名单只允许 12 处「有意为之」的 catch，
 * 每一条都必须在 {@link #WHITELIST} 里写明理由；并且 GATE-03 会反向断言
 * 「白名单里的每一处都真实存在」，防止白名单随代码演进变成空壳。
 *
 * <p><b>防恒真</b>：GATE-00 证明扫描器确实读到了 Controller 文件、确实解析出了方法；
 * GATE-04 用一段内联的坏样本证明检测器会报出违规（若检测器恒返回空，本测试会 FAIL）。
 *
 * @author sunlee
 */
@DisplayName("v1.8.70 静态门禁：Controller 不得 catch(Exception) 吞错")
class ControllerCatchGateV1870Test {

    private static final Path CONTROLLER_DIR = Paths.get("src/main/java/com/sunlee");

    /** 允许保留 catch(Exception) 的位置：简单类名 -> 方法名 -> 理由。 */
    private static final Map<String, Map<String, String>> WHITELIST = new LinkedHashMap<>();

    static {
        // 安全 fail-closed：鉴权判定本身抛异常时必须按「非超管」处理，绝不能因异常放行。
        WHITELIST.put("LedgerPrecheckController", single("isSuperAdmin",
                "鉴权判定异常一律按非超管处理（fail-closed），异常不能让接口放行"));
        WHITELIST.put("DataBackupController", single("isSuperAdmin",
                "鉴权判定异常一律按非超管处理（fail-closed）"));
        WHITELIST.put("DataExcelController", single("isSuperAdmin",
                "鉴权判定异常一律按非超管处理（fail-closed）"));

        // 有意降级：左侧树 / 最大排序码加载失败时返回空树或默认值，避免整页不可用。
        WHITELIST.put("DeptController", two("loadManagerLeftTreeJson", "loadDeptMaxOrderNum",
                "树加载失败返回空树、排序码失败回落 1，属有意降级，避免整页不可用"));
        WHITELIST.put("MenuController", two("loadMenuManagerLeftTreeJson", "loadMenuMaxOrderNum",
                "树加载失败返回仅含根节点的树、排序码失败回落 1，属有意降级"));
        WHITELIST.put("PermissionController", two("loadPermissionManagerLeftTreeJson", "loadPermissionMaxOrderNum",
                "树加载失败返回空树、排序码失败回落 1，属有意降级"));
        WHITELIST.put("UserController", single("loadUserMaxOrderNum",
                "排序码加载失败回落 1，属有意降级"));

        // 有副作用：catch 内要累加 fail、追加 errors 拼装「导入已撤销」报告，不能简单冒泡。
        WHITELIST.put("InportController", single("importInport",
                "catch 内需累加 fail/追加 errors 拼装导入报告，冒泡会丢失逐行结果"));
        WHITELIST.put("OutboundController", single("importSales",
                "catch 内需累加 fail/追加 errors 拼装导入报告，冒泡会丢失逐行结果"));
    }

    private static Map<String, String> single(String method, String reason) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(method, reason);
        return m;
    }

    private static Map<String, String> two(String m1, String m2, String reason) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(m1, reason);
        m.put(m2, reason);
        return m;
    }

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /**
     * 剥离注释与字符串字面量（红线 80/89）。
     *
     * <p>必须先屏蔽字符串：改造说明里大量出现 {@code "catch (Exception e)"} 这类历史写法引用，
     * 不屏蔽就会被当成真实代码；也必须屏蔽字符字面量，否则 {@code '{'} 会破坏花括号配对。
     */
    static String maskCommentsAndStrings(String src) {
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
            } else if (c == '"') {
                sb.append(' ');
                i++;
                while (i < n && src.charAt(i) != '"') {
                    if (src.charAt(i) == '\\' && i + 1 < n) {
                        sb.append(' ');
                        i++;
                    }
                    sb.append(src.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
                if (i < n) {
                    sb.append(' ');
                    i++;
                }
            } else if (c == '\'') {
                sb.append(' ');
                i++;
                while (i < n && src.charAt(i) != '\'') {
                    if (src.charAt(i) == '\\' && i + 1 < n) {
                        sb.append(' ');
                        i++;
                    }
                    sb.append(src.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
                if (i < n) {
                    sb.append(' ');
                    i++;
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static final Pattern METHOD_HEAD =
            Pattern.compile("\\n    (?:public|protected|private)\\s+[\\w<>\\[\\],\\s\\.]+?\\s+(\\w+)\\s*\\(");
    private static final Pattern BROAD_CATCH =
            Pattern.compile("catch\\s*\\(\\s*(?:Exception|Throwable)\\s+(\\w+)\\s*\\)");
    private static final Pattern ANY_CATCH = Pattern.compile("catch\\s*\\([^)]*\\)\\s*\\{");
    private static final Pattern VAGUE_CONST = Pattern.compile(
            "return\\s+ResultObj\\.(ADD_ERROR|UPDATE_ERROR|DELETE_ERROR|DISPATCH_ERROR"
                    + "|BACKINPORT_ERROR|CANCEL_ERROR|RESET_ERROR)\\s*;");

    /** 找出源码中所有 catch(Exception|Throwable) 及其所属方法名。 */
    static List<String[]> findBroadCatches(String masked) {
        List<String[]> out = new ArrayList<>();
        Matcher m = BROAD_CATCH.matcher(masked);
        while (m.find()) {
            String method = "<未知>";
            Matcher mm = METHOD_HEAD.matcher(masked.substring(0, m.start()));
            String last = null;
            while (mm.find()) {
                last = mm.group(1);
            }
            if (last != null) {
                method = last;
            }
            int line = 1;
            for (int k = 0; k < m.start(); k++) {
                if (masked.charAt(k) == '\n') {
                    line++;
                }
            }
            out.add(new String[]{method, String.valueOf(line)});
        }
        return out;
    }

    /**
     * 找出「catch 块体内返回笼统常量错误」的位置。
     *
     * <p>只检查 catch 块，不检查方法体的入口守卫早返回 ——
     * 例如 {@code if (target == null) return ResultObj.DELETE_ERROR;} 属于业务分支而非吞错，
     * 不在 P1-1 的范围内。
     */
    static List<String[]> findCatchBlocksReturningErrorConstants(String masked) {
        List<String[]> out = new ArrayList<>();
        Matcher m = ANY_CATCH.matcher(masked);
        while (m.find()) {
            int open = m.end() - 1;
            int depth = 0;
            int end = -1;
            for (int k = open; k < masked.length(); k++) {
                char c = masked.charAt(k);
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        end = k;
                        break;
                    }
                }
            }
            if (end < 0) {
                continue;
            }
            String body = masked.substring(open + 1, end);
            Matcher vm = VAGUE_CONST.matcher(body);
            if (!vm.find()) {
                continue;
            }
            Matcher mm = METHOD_HEAD.matcher(masked.substring(0, m.start()));
            String last = null;
            while (mm.find()) {
                last = mm.group(1);
            }
            int line = 1;
            for (int k = 0; k < m.start(); k++) {
                if (masked.charAt(k) == '\n') {
                    line++;
                }
            }
            out.add(new String[]{last == null ? "<未知>" : last, String.valueOf(line), vm.group(1)});
        }
        return out;
    }

    private static List<Path> controllerFiles() throws IOException {
        try (Stream<Path> s = Files.walk(CONTROLLER_DIR)) {
            return s.filter(p -> p.getFileName().toString().endsWith("Controller.java"))
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    private static String simpleName(Path p) {
        String f = p.getFileName().toString();
        return f.substring(0, f.length() - ".java".length());
    }

    // ===================== 活性自检 =====================

    @Test
    @DisplayName("GATE-00 扫描器活性：确实读到 Controller 文件，且能解析出方法")
    void scannerIsAlive() throws IOException {
        List<Path> files = controllerFiles();
        assertTrue(files.size() >= 24,
                "扫描到的 Controller 文件数异常（" + files.size() + "），路径可能写错");

        int methods = 0;
        for (Path p : files) {
            String masked = maskCommentsAndStrings(read(p));
            Matcher mm = METHOD_HEAD.matcher(masked);
            while (mm.find()) {
                methods++;
            }
        }
        assertTrue(methods >= 150,
                "解析出的方法数异常（" + methods + "），方法识别正则可能已失效");
    }

    // ===================== 负向断言 =====================

    @Test
    @DisplayName("GATE-01 Controller 中不得出现白名单之外的 catch(Exception|Throwable)")
    void noBroadCatchOutsideWhitelist() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : controllerFiles()) {
            String cls = simpleName(p);
            Map<String, String> allowed = WHITELIST.getOrDefault(cls, Map.of());
            for (String[] hit : findBroadCatches(maskCommentsAndStrings(read(p)))) {
                String method = hit[0];
                if (!allowed.containsKey(method)) {
                    offenders.add(cls + "#" + method + " (L" + hit[1] + ")");
                }
            }
        }
        assertTrue(offenders.isEmpty(),
                "以下位置仍用 catch(Exception) 吞掉真实错误，请删除 try/catch 交给 GlobalExceptionHandler：\n  "
                        + String.join("\n  ", offenders));
    }

    @Test
    @DisplayName("GATE-02 catch 块内不得返回笼统常量错误（真实原因必须冒泡或可读回显）")
    void catchBlocksMustNotReturnVagueConstants() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : controllerFiles()) {
            String cls = simpleName(p);
            for (String[] hit : findCatchBlocksReturningErrorConstants(maskCommentsAndStrings(read(p)))) {
                offenders.add(cls + "#" + hit[0] + " (L" + hit[1] + ") -> " + hit[2]);
            }
        }
        assertTrue(offenders.isEmpty(),
                "以下 catch 块仍返回笼统常量错误（用户看不到真实原因）：\n  "
                        + String.join("\n  ", offenders));
    }

    // ===================== 反向断言：白名单不得腐烂 =====================

    @Test
    @DisplayName("GATE-03 白名单每一处都真实存在（防止白名单变成万能豁免）")
    void whitelistEntriesStillExist() throws IOException {
        Map<String, Path> byName = new LinkedHashMap<>();
        for (Path p : controllerFiles()) {
            byName.put(simpleName(p), p);
        }
        List<String> problems = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map.Entry<String, Map<String, String>> e : WHITELIST.entrySet()) {
            String cls = e.getKey();
            Path p = byName.get(cls);
            if (p == null) {
                problems.add("白名单类不存在：" + cls);
                continue;
            }
            Set<String> actual = new LinkedHashSet<>();
            for (String[] hit : findBroadCatches(maskCommentsAndStrings(read(p)))) {
                actual.add(hit[0]);
                seen.add(cls + "#" + hit[0]);
            }
            for (String method : e.getValue().keySet()) {
                if (!actual.contains(method)) {
                    problems.add("白名单条目已不存在（应从白名单移除）：" + cls + "#" + method);
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n  ", problems));

        // 反向：实际存在的宽 catch 必须全部登记在白名单里（与 GATE-01 互为交叉校验）
        Set<String> declared = new LinkedHashSet<>();
        for (Map.Entry<String, Map<String, String>> e : WHITELIST.entrySet()) {
            for (String m : e.getValue().keySet()) {
                declared.add(e.getKey() + "#" + m);
            }
        }
        Set<String> unregistered = new LinkedHashSet<>(seen);
        unregistered.removeAll(declared);
        assertTrue(unregistered.isEmpty(), "以下宽 catch 未登记在白名单：" + unregistered);
    }

    // ===================== 检测器自检（防恒真） =====================

    @Test
    @DisplayName("GATE-04 检测器自检：坏样本必须被报出（否则 GATE-01 恒真）")
    void detectorReportsBadSample() {
        String bad = "class DemoController {\n"
                + "    public ResultObj addDemo() {\n"
                + "        try {\n"
                + "            service.save();\n"
                + "            return ResultObj.ADD_SUCCESS;\n"
                + "        } catch (Exception e) {\n"
                + "            return ResultObj.ADD_ERROR;\n"
                + "        }\n"
                + "    }\n"
                + "}\n";
        List<String[]> hits = findBroadCatches(maskCommentsAndStrings(bad));
        assertEquals(1, hits.size(), "检测器未能识别坏样本中的 catch (Exception e)");
        assertEquals("addDemo", hits.get(0)[0], "检测器未能把 catch 归属到正确方法");
    }

    @Test
    @DisplayName("GATE-05 屏蔽有效性：注释与字符串里的 catch(Exception) 不得被误报")
    void maskingPreventsFalsePositives() {
        String tricky = "class DemoController {\n"
                + "    /** 历史写法：catch (Exception e) { return ResultObj.ADD_ERROR; } */\n"
                + "    public ResultObj ok() {\n"
                + "        // catch (Exception e) 不应被当成真实代码\n"
                + "        String note = \"改造前是 catch (Exception e) { return ResultObj.ADD_ERROR; }\";\n"
                + "        char brace = '{';\n"
                + "        return new ResultObj(200, note + brace);\n"
                + "    }\n"
                + "}\n";
        List<String[]> hits = findBroadCatches(maskCommentsAndStrings(tricky));
        assertTrue(hits.isEmpty(),
                "屏蔽失效：注释/字符串中的 catch(Exception) 被当成了真实代码 " + hits.size() + " 处");
        assertFalse(maskCommentsAndStrings(tricky).contains("catch (Exception"),
                "屏蔽后仍残留 catch (Exception) 字面量");
    }

    @Test
    @DisplayName("GATE-06 GATE-02 检测器自检：catch 内返回常量必须被报出，入口守卫早返回不得误报")
    void vagueConstantDetectorSelfTest() {
        String bad = "class DemoController {\n"
                + "    public ResultObj addDemo() {\n"
                + "        try {\n"
                + "            service.save();\n"
                + "        } catch (java.io.IOException e) {\n"
                + "            return ResultObj.ADD_ERROR;\n"
                + "        }\n"
                + "        return ResultObj.ADD_SUCCESS;\n"
                + "    }\n"
                + "    public ResultObj delDemo(Integer id) {\n"
                + "        if (id == null) {\n"
                + "            return ResultObj.DELETE_ERROR;\n"
                + "        }\n"
                + "        return ResultObj.DELETE_SUCCESS;\n"
                + "    }\n"
                + "}\n";
        List<String[]> hits = findCatchBlocksReturningErrorConstants(maskCommentsAndStrings(bad));
        assertEquals(1, hits.size(), "检测器应只报出 catch 块内的那一处，实际 " + hits.size() + " 处");
        assertEquals("addDemo", hits.get(0)[0], "检测器未能归属到正确方法");
        assertEquals("ADD_ERROR", hits.get(0)[2], "检测器未识别出常量名");
    }
}
