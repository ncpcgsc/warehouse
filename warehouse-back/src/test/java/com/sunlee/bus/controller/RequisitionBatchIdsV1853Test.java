package com.sunlee.bus.controller;

import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 · 批次 3 / D-03：批量明细 ID 解析闸门。
 *
 * <p>被守护的缺陷：{@code ids.split(",")} 后仅做格式过滤，超长 ID 串会生成超大 IN 子句。
 * 正常前端 todo 页每页最多 500 行（loadAllRequisition 已用 safeLimit），故上限对正常请求透明。
 */
@DisplayName("v1.8.53 / D-03：loadItemsBatch 批量上限")
class RequisitionBatchIdsV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path CONTROLLER =
            MAIN_JAVA.resolve("com/sunlee/bus/controller/RequisitionController.java");

    @Test
    @DisplayName("T-D03-01 空入参返回空集合，不触库")
    void emptyInputReturnsEmpty() {
        assertTrue(RequisitionController.parseBatchIds(null).isEmpty());
        assertTrue(RequisitionController.parseBatchIds("").isEmpty());
        assertTrue(RequisitionController.parseBatchIds(" , , ").isEmpty());
    }

    @Test
    @DisplayName("T-D03-02 去重且保持首次出现顺序（Service 的 Map 键序契约）")
    void dedupeKeepsInsertionOrder() {
        List<Integer> ids = new ArrayList<>(RequisitionController.parseBatchIds("3,1,3, 2 ,1,4"));
        assertEquals(List.of(3, 1, 2, 4), ids);
    }

    @Test
    @DisplayName("T-D03-03 非法 token 被忽略的既有容错语义保持不变")
    void invalidTokensAreSkipped() {
        List<Integer> ids = new ArrayList<>(RequisitionController.parseBatchIds("1,abc,,2,99999999999999999999,3"));
        assertEquals(List.of(1, 2, 3), ids);
    }

    @Test
    @DisplayName("★ T-D03-04 恰好 500 个不同 ID 放行，501 个拒绝")
    void boundaryOfMaxIds() {
        String exactly = java.util.stream.IntStream.range(0, 500)
                .mapToObj(String::valueOf).collect(Collectors.joining(","));
        assertEquals(500, RequisitionController.parseBatchIds(exactly).size());

        String over = java.util.stream.IntStream.range(0, 501)
                .mapToObj(String::valueOf).collect(Collectors.joining(","));
        BusinessException e = assertThrows(BusinessException.class,
                () -> RequisitionController.parseBatchIds(over));
        assertTrue(e.getMessage().contains("最多支持 500"));
    }

    @Test
    @DisplayName("★ T-D03-05 重复 ID 不占用额度（按去重后计数）")
    void duplicatesDoNotConsumeQuota() {
        String repeated = String.join(",", Collections.nCopies(2000, "7"));
        assertEquals(1, RequisitionController.parseBatchIds(repeated).size());
    }

    @Test
    @DisplayName("T-D03-06 超长原始文本在 split 之前被拒绝")
    void oversizedTextIsRejectedBeforeSplit() {
        String huge = "1".repeat(RequisitionController.MAX_BATCH_IDS_TEXT + 1);
        BusinessException e = assertThrows(BusinessException.class,
                () -> RequisitionController.parseBatchIds(huge));
        assertTrue(e.getMessage().contains("参数过长"));
    }

    @Test
    @DisplayName("T-D03-07 上限与分页插件 maxLimit 对齐（正常页面永不触发）")
    void limitAlignedWithPaging() {
        assertEquals(PaginationUtil.MAX_LIMIT, RequisitionController.MAX_BATCH_IDS);
        assertEquals(PaginationUtil.safeLimit(100000, 10), RequisitionController.MAX_BATCH_IDS);
    }

    @Test
    @DisplayName("T-D03-08 静态门禁：端点走统一解析方法，不再内联 split")
    void endpointUsesSharedParser() throws IOException {
        String code = code(CONTROLLER);
        assertTrue(code.contains("parseBatchIds(ids)"));
        assertEquals(1, count(code, "ids.split(\",\")"),
                "split 只允许存在于统一解析方法内");
        assertTrue(code.contains("result.size() > MAX_BATCH_IDS"));
        assertTrue(code.contains("confirmRequisition"), "活性锚点：同文件其它端点确实存在");
    }

    @Test
    @DisplayName("★ 活性反证：内联 split 检测算子能识别旧形态")
    void detectorIsAlive() throws IOException {
        assertTrue("for (String s : ids.split(\",\")) { validIds.add(Integer.parseInt(t)); }"
                .contains("ids.split(\",\")"));
        assertTrue(code(CONTROLLER).contains("ids.split(\",\")"),
                "统一解析方法内确有 split；读不到说明扫描路径/剥离逻辑不可信");
        assertFalse(code(CONTROLLER).contains("java.util.List<Integer> validIds = new java.util.ArrayList<>()"));
    }

    private static String code(Path p) throws IOException {
        String t = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
        t = t.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    private static int count(String text, String needle) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }
}
