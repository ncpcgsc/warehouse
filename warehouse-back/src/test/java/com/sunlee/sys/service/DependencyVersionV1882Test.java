package com.sunlee.sys.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.82 / P2-5：依赖升版门禁断言（断言先行）。
 *
 * <p>评估发现三项依赖滞后：hutool 5.8.25、druid 1.2.20、mysql-connector-j 由 Spring Boot
 * BOM 管 9.4.0。本迭代升到 5.8.42 / 1.2.27 / 9.5.0，并显式钉 connector 版本
 * （避免 BOM 随 Spring Boot 升版静默漂移）。
 *
 * <p>同时守住两条不为本次升版破坏的红线：
 * ① POI 必须仍为 5.4.1（CVE-2025-31672 修复版本，hutool-poi 传递依赖不得覆盖）；
 * ② 显式版本属性必须存在且唯一，防止误改成重复声明。
 *
 * <p>拦截实验：把 pom 版本临时回退到旧值，本测试必须 FAIL；还原后逐字节一致。
 */
class DependencyVersionV1882Test {

    private static final Path POM = Paths.get("pom.xml");

    private String pomText() throws IOException {
        assertTrue(Files.exists(POM), "测试须在 warehouse-back 模块根运行，未找到 pom.xml");
        return new String(Files.readAllBytes(POM), StandardCharsets.UTF_8);
    }

    private int countOccurrences(String text, String token) {
        int n = 0, from = 0;
        while ((from = text.indexOf(token, from)) >= 0) {
            n++;
            from += token.length();
        }
        return n;
    }

    @Test
    @DisplayName("hutool 升到 5.8.42")
    void hutoolAtTarget() throws IOException {
        String pom = pomText();
        assertTrue(pom.contains("<hutool.version>5.8.42</hutool.version>"),
                "hutool 必须为 5.8.42（当前 pom 未升版）");
        assertFalse(pom.contains("<hutool.version>5.8.25</hutool.version>"),
                "旧版本 5.8.25 必须已移除");
    }

    @Test
    @DisplayName("druid 升到 1.2.27")
    void druidAtTarget() throws IOException {
        String pom = pomText();
        assertTrue(pom.contains("<druid.version>1.2.27</druid.version>"),
                "druid 必须为 1.2.27（当前 pom 未升版）");
        assertFalse(pom.contains("<druid.version>1.2.20</druid.version>"),
                "旧版本 1.2.20 必须已移除");
    }

    @Test
    @DisplayName("connector 显式钉 9.5.0（覆盖 BOM 9.4.0，防静默漂移）")
    void connectorPinnedAt950() throws IOException {
        String pom = pomText();
        assertTrue(pom.contains("<mysql.version>9.5.0</mysql.version>"),
                "必须显式声明 mysql.version=9.5.0，不能依赖 BOM 的 9.4.0");
        assertFalse(pom.contains("<mysql.version>9.4.0</mysql.version>"),
                "BOM 旧版本 9.4.0 显式声明不得残留");
    }

    @Test
    @DisplayName("红线：POI 版本属性仍为 5.4.1（CVE 修复版，未被 hutool 覆盖）")
    void poiStaysAt541() throws IOException {
        String pom = pomText();
        assertTrue(pom.contains("<version>5.4.1</version>"),
                "poi-ooxml 必须为 5.4.1，CVE-2025-31672 修复不可回退");
        assertFalse(pom.contains("<version>5.2.5</version>"),
                "存在漏洞的 poi 5.2.5 不得回退");
    }

    @Test
    @DisplayName("三项版本属性各声明一次，无重复/无遗漏")
    void eachVersionDeclaredOnce() throws IOException {
        String pom = pomText();
        assertTrue(countOccurrences(pom, "<hutool.version>") == 1, "hutool.version 声明必须唯一");
        assertTrue(countOccurrences(pom, "<druid.version>") == 1, "druid.version 声明必须唯一");
        assertTrue(countOccurrences(pom, "<mysql.version>") == 1, "mysql.version 声明必须唯一");
    }
}
