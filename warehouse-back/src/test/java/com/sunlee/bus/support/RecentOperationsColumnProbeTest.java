package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.service.IOutboundReturnService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DAT-01 前置探针（v1.8.51）：核实「最近操作」退库分支的排序列是否真能落到物理列。
 *
 * <p>现有 {@code GoodsStatsSupport#buildRecentOperations()} 用
 * {@code new QueryWrapper<OutboundReturn>().orderByDesc("outboundReturnTime")}。
 * 实体 {@code OutboundReturn#outboundReturnTime} 带 {@code @TableField("salesbacktime")}，
 * 而 {@code bus_salesback} 的物理列是 {@code salesbacktime}，并不存在
 * {@code outboundReturnTime}。若 MyBatis-Plus 的 QueryWrapper（非 Lambda）不做
 * property→column 映射，生成的字面 SQL 会报 ERROR 1054。
 *
 * <p>本探针只做只读查询，不改数据、不依赖表内是否有行（ORDER BY 未知列在解析期即报错），
 * 结论用于决定 DAT-01 的 UNION ALL 是否必须改用物理列名。
 */
@DisplayName("DAT-01 探针：退库最近操作排序列映射核实")
class RecentOperationsColumnProbeTest extends AbstractDbTest {

    @Autowired
    private IOutboundReturnService outboundReturnService;

    @Test
    @DisplayName("用 Java 字段名排序：若抛 1054 则说明 QueryWrapper 未做列映射")
    void probeJavaFieldOrderColumn() {
        Exception thrown = null;
        try {
            outboundReturnService.list(new QueryWrapper<OutboundReturn>()
                    .orderByDesc("outboundReturnTime")
                    .last("LIMIT 10"));
        } catch (Exception e) {
            thrown = e;
        }
        // 打印结论（不强行断言成功/失败，先把事实落到 surefire 输出）
        System.out.println("[DAT-01 PROBE] Java字段名 outboundReturnTime 查询异常 = "
                + (thrown == null ? "无（QueryWrapper 已映射或表为空被优化）" : thrown.getClass().getSimpleName() + ": " + rootMessage(thrown)));
    }

    @Test
    @DisplayName("用物理列名 salesbacktime 排序必须可正常执行")
    void probePhysicalColumnOrderWorks() {
        assertDoesNotThrow(() -> outboundReturnService.list(new QueryWrapper<OutboundReturn>()
                .orderByDesc("salesbacktime")
                .last("LIMIT 10")), "物理列名 salesbacktime 必须可执行");
        assertTrue(true);
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        String m = t.getMessage();
        while (c.getCause() != null) {
            c = c.getCause();
            if (c.getMessage() != null) m = c.getMessage();
        }
        return String.valueOf(m);
    }
}
