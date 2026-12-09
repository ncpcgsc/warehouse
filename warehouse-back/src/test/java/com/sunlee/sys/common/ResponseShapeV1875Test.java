package com.sunlee.sys.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * v1.8.75 / P2-1：响应体 DTO 的 JSON 契约不变性门禁。
 *
 * <p><b>为什么需要这个测试</b>：本轮把 12 处端点从裸 {@code Map<String,Object>} 换成具名 DTO，
 * 承诺「前端零改动」。若 DTO 的字段名、字段顺序或序列化策略与原 Map 有任何偏差，
 * 前端会出现静默故障（读不到字段 → 排序码 undefined、查重失效、图片路径解析失败），
 * 而现有测试全部只断言 Java 层取值，<b>断言不到 JSON 形态</b>。
 *
 * <p><b>断言纪律（红线 73/75）</b>：期望值全部为<b>手写的 JSON 字面量</b>，
 * 独立于被测 DTO 生成 —— 不用「序列化 DTO 再与序列化 Map 比较」（那属自证恒真，
 * 两者共用同一个 ObjectMapper，配置漂移会同时影响双方而测不出来）。
 *
 * <p><b>前提</b>：生产 {@code application.yml} 的 {@code spring.jackson} 只配了
 * {@code date-format} / {@code time-zone}，无命名策略、无 null 包含策略，
 * 故默认 {@link ObjectMapper} 对本组无日期、无 null 的 DTO 与生产行为一致。
 */
class ResponseShapeV1875Test {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("★ ValueResult 序列化后必须逐字等于 {\"value\":...}（原 map.put(\"value\", x)）")
    void valueResultKeepsContract() throws Exception {
        assertEquals("{\"value\":7}", mapper.writeValueAsString(new ValueResult<>(7)));
        assertEquals("{\"value\":1}", mapper.writeValueAsString(new ValueResult<>(1)));
        assertEquals("{\"value\":true}", mapper.writeValueAsString(new ValueResult<>(true)));
        assertEquals("{\"value\":false}", mapper.writeValueAsString(new ValueResult<>(false)));
        assertEquals("{\"value\":\"\"}", mapper.writeValueAsString(new ValueResult<>("")));
        assertEquals("{\"value\":\"zhangsan\"}", mapper.writeValueAsString(new ValueResult<>("zhangsan")));
    }

    @Test
    @DisplayName("★ ExistsResult 必须序列化为 {\"exists\":...}（Lombok isExists() → exists）")
    void existsResultKeepsContract() throws Exception {
        assertEquals("{\"exists\":true}", mapper.writeValueAsString(new ExistsResult(true)));
        assertEquals("{\"exists\":false}", mapper.writeValueAsString(new ExistsResult(false)));
    }

    @Test
    @DisplayName("★ BatchSaveResult 字段顺序必须为 code→msg→batchno→rows（原 LinkedHashMap put 顺序）")
    void batchSaveResultKeepsContractAndOrder() throws Exception {
        String actual = mapper.writeValueAsString(
                new BatchSaveResult(200, "批量出库成功", "CK2612090001", 3));
        assertEquals("{\"code\":200,\"msg\":\"批量出库成功\",\"batchno\":\"CK2612090001\",\"rows\":3}", actual);
        // 字段顺序是契约的一部分：前端若按位置解析（极少见但存在），顺序变化会静默错位
        assertEquals(1, actual.indexOf("\"code\""), "code 必须是第一个字段（紧跟左花括号）");
        assertEquals(true, actual.indexOf("\"code\"") < actual.indexOf("\"msg\""), "code 必须先于 msg");
        assertEquals(true, actual.indexOf("\"msg\"") < actual.indexOf("\"batchno\""), "msg 必须先于 batchno");
        assertEquals(true, actual.indexOf("\"batchno\"") < actual.indexOf("\"rows\""), "batchno 必须先于 rows");
    }

    @Test
    @DisplayName("★ UploadResult 必须序列化为 {\"path\":...}")
    void uploadResultKeepsContract() throws Exception {
        assertEquals("{\"path\":\"2026-12-09/abc123_temp\"}",
                mapper.writeValueAsString(new UploadResult("2026-12-09/abc123_temp")));
    }

    @Test
    @DisplayName("★ 反向断言：DTO 与原 Map 实现的 JSON 完全一致（防止后续有人改字段名/加字段）")
    void dtoMatchesLegacyMapImplementation() throws Exception {
        // 排序码（Integer）
        Map<String, Object> legacyOrder = new LinkedHashMap<>();
        legacyOrder.put("value", 7);
        assertEquals(mapper.writeValueAsString(legacyOrder),
                mapper.writeValueAsString(new ValueResult<>(7)));

        // 子节点判定（Boolean）
        Map<String, Object> legacyChildren = new LinkedHashMap<>();
        legacyChildren.put("value", true);
        assertEquals(mapper.writeValueAsString(legacyChildren),
                mapper.writeValueAsString(new ValueResult<>(true)));

        // 编码查重
        Map<String, Object> legacyExists = new LinkedHashMap<>();
        legacyExists.put("exists", false);
        assertEquals(mapper.writeValueAsString(legacyExists),
                mapper.writeValueAsString(new ExistsResult(false)));

        // 批量提交
        Map<String, Object> legacyBatch = new LinkedHashMap<>();
        legacyBatch.put("code", 200);
        legacyBatch.put("msg", "多商品入库成功");
        legacyBatch.put("batchno", "RK2612090001");
        legacyBatch.put("rows", 5);
        assertEquals(mapper.writeValueAsString(legacyBatch),
                mapper.writeValueAsString(new BatchSaveResult(200, "多商品入库成功", "RK2612090001", 5)));

        // 上传
        Map<String, Object> legacyUpload = new LinkedHashMap<>();
        legacyUpload.put("path", "2026-12-09/x_temp");
        assertEquals(mapper.writeValueAsString(legacyUpload),
                mapper.writeValueAsString(new UploadResult("2026-12-09/x_temp")));
    }

    @Test
    @DisplayName("★ DTO 不得多出任何字段（无 serialVersionUID 泄漏、无多余 getter）")
    void dtoHasNoExtraFields() throws Exception {
        // 用反序列化后的键集合判定，比字符串切分可靠（切分对嵌套/转义敏感）
        assertEquals(1, mapper.readValue(mapper.writeValueAsString(new ValueResult<>(1)), Map.class).size(),
                "ValueResult 只能有 value 一个字段");
        assertEquals(1, mapper.readValue(mapper.writeValueAsString(new ExistsResult(true)), Map.class).size(),
                "ExistsResult 只能有 exists 一个字段");
        assertEquals(1, mapper.readValue(mapper.writeValueAsString(new UploadResult("p")), Map.class).size(),
                "UploadResult 只能有 path 一个字段");
        assertEquals(4, mapper.readValue(
                        mapper.writeValueAsString(new BatchSaveResult(200, "m", "b", 1)), Map.class).size(),
                "BatchSaveResult 只能有 code/msg/batchno/rows 四个字段");
    }
}
