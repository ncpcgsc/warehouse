package com.sunlee.sys.service;


import com.sunlee.bus.service.impl.ExcelImportService;
import com.sunlee.bus.service.impl.StockRecomputeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 批次 2（性能 H3）防回退断言：{@code ExcelImportService.importData()} 不得再挂方法级
 * {@code @Transactional}。
 *
 * <p><b>背景</b>：v1.8.45 及以前的 {@code importData()} 整个方法挂 {@code @Transactional}，
 * 导致「Excel 解析（纯 CPU/IO）」与「导入前快照（外部 dump 子进程，大库数十秒）」都留在事务边界内：
 * 长时间占用数据库连接与事务快照，且按<b>红线 35</b>，外部进程不可回滚、放事务内只换来长期持锁、
 * 零保护作用。v1.8.46 改为「事务外解析 → 事务外快照 → {@code TransactionTemplate} 只包裹
 * 清空/写入/重算/恒等式校验」。
 *
 * <p><b>为什么用结构断言而不是端到端导入测试</b>：{@code importData()} 会
 * {@code purgeTables} 清空业务表，端到端跑一次等于拿生产数据当夹具（红线 51 同类风险）；
 * 而本测试要防的回归是「有人图省事把 {@code @Transactional} 加回方法上」，
 * 这恰好是一个纯结构事实，反射断言即可精准锁死，零副作用、毫秒级。
 *
 * <p>配套断言：{@code TransactionTemplate} 与 {@code PlatformTransactionManager} 依赖确实存在
 * （防止有人删掉编程式事务却忘记恢复注解，导致导入彻底失去事务保护——那才是真正的数据事故）。
 *
 * @author sunlee
 */
@DisplayName("ExcelImportService 事务边界防回退 (批次2 H3)")
class ExcelImportServiceTxBoundaryTest {

    @Test
    @DisplayName("T-H3-01 importData 不得挂方法级 @Transactional（解析与快照必须在事务外）")
    void importData_mustNotBeAnnotatedTransactional() throws Exception {
        Method m = ExcelImportService.class.getMethod("importData");

        Transactional annotation =
                AnnotatedElementUtils.findMergedAnnotation(m, Transactional.class);

        assertNull(annotation,
                "importData 不应再挂方法级 @Transactional："
                        + "Excel 解析与导入前快照必须在事务外，事务只包裹「清空→写入→重算→恒等式校验」"
                        + "（红线 35：外部 dump 不可回滚，放事务内只长期持锁）");
    }

    @Test
    @DisplayName("T-H3-02 类级不得挂 @Transactional（否则方法级移除无效）")
    void class_mustNotBeAnnotatedTransactional() {
        Transactional annotation =
                AnnotatedElementUtils.findMergedAnnotation(ExcelImportService.class, Transactional.class);

        assertNull(annotation, "ExcelImportService 类级不应挂 @Transactional，否则 importData 仍被隐式纳入事务");
    }

    @Test
    @DisplayName("T-H3-03 编程式事务依赖必须存在（防误删导致导入彻底失去事务保护）")
    void transactionManagerDependency_mustExist() throws Exception {
        java.lang.reflect.Field f =
                ExcelImportService.class.getDeclaredField("transactionManager");

        assertNotNull(f, "缺少 transactionManager 字段：编程式事务无法建立，导入将失去回滚保护");
        assertFalse(java.lang.reflect.Modifier.isStatic(f.getModifiers()), "transactionManager 应为实例字段（由 Spring 注入）");
    }
}
