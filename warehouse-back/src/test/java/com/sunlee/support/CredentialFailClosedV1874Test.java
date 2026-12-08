package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.74 / P0-1：补齐凭证 fail-closed 的 Java 源码盲点。
 *
 * <p>v1.8.69 已把 jar 内 application.yml 的 {@code password: ${DB_PASSWORD}} 改为无默认值，
 * 但 {@code MariadbDumpSupport} 的 {@code @Value("${spring.datasource.druid.password:123456}")}
 * 仍保留默认值：当 yml 该行被整行移除（如某 profile 覆盖）时，会静默回退到弱口令，
 * 与 fail-closed 语义矛盾。本测试锁定该注解不得带默认值。
 *
 * <p><b>防恒真（红线 73/75/89）</b>：判定逻辑抽成 {@link #hasDefault(String)}，
 * 对带默认值的坏样本必须为 true、对好样本必须为 false；负向断言前先做活性断言，
 * 确保确实读到了源码与注解行。
 *
 * @author sunlee
 */
@DisplayName("v1.8.74 门禁：Java 源码凭证无默认值回退")
class CredentialFailClosedV1874Test {

    private static final Path SRC =
            Paths.get("src/main/java/com/sunlee/sys/service/MariadbDumpSupport.java");
    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    /**
     * 判定一行 @Value 注解是否为 spring.datasource.druid.password 且带默认值。
     * 只识别该 key，避免把 username 的 {@code :root} 误判为口令回退。
     */
    static boolean hasDefault(String line) {
        int i = line.indexOf("spring.datasource.druid.password");
        if (i < 0) {
            return false;
        }
        return line.substring(i).contains(":");
    }

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("SCAN-01 ★ 判定器判别性：坏样本命中、好样本不命中（防恒真）")
    void scannerDiscriminatesBadAndGoodSamples() {
        assertTrue(hasDefault("@Value(\"${spring.datasource.druid.password:123456}\")"),
                "判定器必须能检出带默认值的坏样本");
        assertFalse(hasDefault("@Value(\"${spring.datasource.druid.password}\")"),
                "判定器不得把无默认值的注解误判为有默认值");
        assertFalse(hasDefault("@Value(\"${spring.datasource.druid.username:root}\")"),
                "判定器不得把 username 的默认值误判为口令回退");
    }

    @Test
    @DisplayName("GATE-01 ★ MariadbDumpSupport 口令 @Value 不得带默认值")
    void dumpSupportPasswordHasNoDefault() throws IOException {
        String src = read(SRC);
        // 活性：确实读到了目标源码与类声明
        assertTrue(src.contains("class MariadbDumpSupport"), "未读到 MariadbDumpSupport 源码");

        List<String> valueLines = Arrays.stream(src.split("\n", -1))
                .map(String::trim)
                .filter(l -> l.startsWith("@Value("))
                .collect(Collectors.toList());
        assertTrue(valueLines.stream().anyMatch(l -> l.contains("spring.datasource.druid.password")),
                "活性锚点缺失：未找到口令 @Value 注解，扫描对象可能已变");

        List<String> offending = valueLines.stream().filter(CredentialFailClosedV1874Test::hasDefault)
                .collect(Collectors.toList());
        assertEquals(List.of(), offending, "口令 @Value 不得带默认值 → " + offending);
    }

    @Test
    @DisplayName("GATE-02 ★ 全后端源码无 :123456 形式的口令默认值（剥注释后）")
    void noWeakPasswordDefaultInMainSource() throws IOException {
        List<Path> files = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.walk(MAIN_JAVA)) {
            files.addAll(s.filter(p -> p.toString().endsWith(".java"))
                    .collect(Collectors.toList()));
        }
        assertTrue(files.size() >= 200, "活性：后端源码文件数异常偏少：" + files.size());

        List<String> offenders = new ArrayList<>();
        for (Path p : files) {
            String stripped = stripComments(read(p));
            for (String line : stripped.split("\n", -1)) {
                if (line.contains("spring.datasource.druid.password:123456")) {
                    offenders.add(MAIN_JAVA.relativize(p) + " → " + line.trim());
                }
            }
        }
        assertEquals(List.of(), offenders, "后端源码不得残留口令默认值 → " + offenders);
    }

    /** 剥 Java 行注释与块注释（保留字符串字面量，因为 @Value 的值正是字符串内容）。 */
    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
