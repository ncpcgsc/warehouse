package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * v1.8.53 候选 / E-02：pinyin4j 候选数组为空时不得让接口 500。
 *
 * <p>真实字典里「未收录汉字」难以稳定复现，因此把取首拼音的逻辑抽成
 * {@link PinyinUtils#firstPinyin(String[], char)} 包级方法，用 null / 空数组 /
 * 含 null / 空串四种输入直接覆盖；{@code getPingYin} 的用例则负责证明正常路径未被改坏。
 */
@DisplayName("E-02 拼音候选数组空值保护")
class PinyinUtilsV1853Test {

    private static final char RARE = '\u9FA5'; // CJK 统一汉字末位，字典覆盖不稳定

    @Test
    @DisplayName("E-02-01 返回 null 时保留原字符")
    void nullArrayKeepsOriginalChar() {
        assertEquals(String.valueOf(RARE), PinyinUtils.firstPinyin(null, RARE));
    }

    @Test
    @DisplayName("E-02-02 返回空数组时保留原字符")
    void emptyArrayKeepsOriginalChar() {
        assertEquals(String.valueOf(RARE), PinyinUtils.firstPinyin(new String[0], RARE));
    }

    @Test
    @DisplayName("E-02-03 数组首元素为 null 时保留原字符")
    void nullFirstElementKeepsOriginalChar() {
        assertEquals(String.valueOf(RARE), PinyinUtils.firstPinyin(new String[]{null}, RARE));
    }

    @Test
    @DisplayName("E-02-04 数组首元素为空串时保留原字符")
    void blankFirstElementKeepsOriginalChar() {
        assertEquals(String.valueOf(RARE), PinyinUtils.firstPinyin(new String[]{""}, RARE));
    }

    @Test
    @DisplayName("E-02-05 有候选时仍取首个（多音字取首选读音，行为零改动）")
    void firstCandidateStillWins() {
        assertEquals("zhong", PinyinUtils.firstPinyin(new String[]{"zhong", "zhong1"}, '中'));
    }

    @Test
    @DisplayName("★ E-02-06 活性：常用汉字正常路径仍返回拼音")
    void commonChineseStillConverts() {
        assertEquals("zhangsan", PinyinUtils.getPingYin("张三"));
    }

    @Test
    @DisplayName("E-02-07 非汉字原样保留（数字/字母/空格混合）")
    void nonChineseCharsAreKept() {
        assertEquals("A1-b", PinyinUtils.getPingYin("A1-b"));
    }

    @Test
    @DisplayName("E-02-08 边界汉字不得抛异常，且输出不得吞成空串")
    void rareCharNeverThrowsOrDrops() {
        // 红线 66：首版断言「单字输入必产出单字输出」被实测否证 —— pinyin4j 2.5.0
        // 其实收录了 \u9FA5（龥），返回 "yue"（3 字符）。只有「字典未收录」时才保留
        // 单个原字符，而该分支无法从公开字典稳定构造，故由 firstPinyin 的 4 条直接
        // 单测覆盖；本用例只负责证明 getPingYin 真实路径不抛异常、不吞成空串。
        String out = PinyinUtils.getPingYin(String.valueOf(RARE));
        assertNotNull(out);
        assertFalse(out.isEmpty(), "汉字不得被吞成空串");
        assertFalse(out.equals("*"), "非空输入不得退化成 * 占位符");
    }

    @Test
    @DisplayName("E-02-09 null / 空串 / 字面量 null 仍按原契约返回 *")
    void blankInputsKeepLegacyContract() {
        assertEquals("*", PinyinUtils.getPingYin(null));
        assertEquals("*", PinyinUtils.getPingYin(""));
        assertEquals("*", PinyinUtils.getPingYin("null"));
    }

    @Test
    @DisplayName("E-02-10 混排输入：汉字转拼音、其余保留，长度不因兜底而错乱")
    void mixedInputKeepsEveryCharacter() {
        String out = PinyinUtils.getPingYin("张A中");
        assertEquals("zhangAzhong", out);
    }
}
