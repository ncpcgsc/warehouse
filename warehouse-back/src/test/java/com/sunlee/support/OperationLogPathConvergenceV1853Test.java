package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 · 批次 2 / T-04：操作日志写入路径收敛的静态门禁。
 *
 * <p><b>被守护的缺陷</b>：{@code RequisitionController#confirmRequisition} 的 @OpLog 与
 * {@code RequisitionServiceImpl#writeLog} 对同一次「确认出库」双写 2 条日志，
 * 且后者在类级 @Transactional 主事务内同步 INSERT（与 CON-11 目标相反）。
 *
 * <p><b>红线 66</b>：源码注释里保留了「请勿恢复 @OpLog」「原实现直接 save」等历史说明，
 * 必须先用 stripComments 剥离注释再扫描，否则会把注释里的历史写法当成真实代码而误判。
 * 同时用 GoodsController 里真实存在的 @OpLog 做活性锚点，证明检测算子不是空转。
 */
@DisplayName("v1.8.53 / T-04：领料日志写入路径收敛")
class OperationLogPathConvergenceV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /** 去掉块注释与行注释；源码里刻意保留了历史写法说明，必须剥离后再判形态 */
    private static String code(Path p) throws IOException {
        String t = read(p).replace("\r\n", "\n");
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

    private static Path controller() {
        return MAIN_JAVA.resolve("com/sunlee/bus/controller/RequisitionController.java");
    }

    private static Path service() {
        return MAIN_JAVA.resolve("com/sunlee/bus/service/impl/RequisitionServiceImpl.java");
    }

    @Test
    @DisplayName("★ 活性锚点：扫描器确实能读到 @OpLog（防止路径写错导致全绿假象）")
    void scannerIsAlive() throws IOException {
        assertTrue(Files.exists(controller()));
        assertTrue(Files.exists(service()));
        String goods = code(MAIN_JAVA.resolve("com/sunlee/bus/controller/GoodsController.java"));
        assertTrue(goods.contains("@OpLog"),
                "其它 Controller 仍在使用 @OpLog，若读不到说明扫描路径/剥离逻辑不可信");
        // 反向活性：本轮目标文件里确实含有「确认出库」这个方法
        assertTrue(code(controller()).contains("confirmRequisition"));
    }

    @Test
    @DisplayName("★ T04-01 确认出库不再有 Controller 侧 @OpLog 埋点（消除双写）")
    void controllerHasNoDuplicateOpLog() throws IOException {
        String c = code(controller());
        assertFalse(c.contains("@OpLog"), "confirmRequisition 的 @OpLog 必须移除");
        assertFalse(c.contains("OpLog"), "@OpLog 的 import 也必须一并清理");
        assertFalse(c.contains("operationLogService"), "Controller 不得出现第三条日志写入路径");
    }

    @Test
    @DisplayName("★ T04-02 Service 不再于主事务内同步 save 日志")
    void serviceNoLongerSavesInsideMainTransaction() throws IOException {
        String s = code(service());
        assertFalse(s.contains("operationLogService.save"), "主事务内同步 INSERT 必须移除");
        assertFalse(s.contains("IOperationLogService"), "旧日志服务依赖必须移除");
        assertFalse(s.contains("new OperationLog("), "不得再手工组装日志实体");
        assertFalse(s.contains("opLog.setModule(\"出库申请\")"), "模块名不得再硬编码");
    }

    @Test
    @DisplayName("★ T04-03 四个单据动作统一收敛到 OperationLogSupport（afterCommit 异步）")
    void fourActionsUseSingleSupportPath() throws IOException {
        String s = code(service());
        assertTrue(s.contains("operationLogSupport.write(BizModuleEnum.REQUISITION"),
                "统一入口必须是 OperationLogSupport + REQUISITION 枚举");
        assertEquals(1, count(s, "operationLogSupport.write("),
                "写入支撑只应有 1 处调用点（private writeLog 内）");
        assertEquals(4, count(s, "writeLog(\""),
                "提交 / 确认出库 / 驳回 / 删除 四个动作仍各有日志，不得漏埋点");
        assertTrue(s.contains("@Transactional"), "类级事务边界未被破坏");
    }

    @Test
    @DisplayName("★ T04-04 OperationLogSupport 仍是事务结束后投递（未被本轮换回同步写）")
    void supportStillDispatchesAfterCommit() throws IOException {
        String support = code(MAIN_JAVA.resolve("com/sunlee/bus/support/OperationLogSupport.java"));
        assertTrue(support.contains("afterCommit()"), "提交路径必须保留");
        assertTrue(support.contains("ReplayContext.holdRollbackTrace"),
                "回滚留痕必须经重放上下文挂起（T-01 联动）");
        assertTrue(support.contains("logExecutor.execute"), "仍走有界异步执行器");
    }

    @Test
    @DisplayName("拦截实验：剥离注释后仍能从真实源码检出旧形态（证明门禁非空转）")
    void legacyShapeWouldBeDetected() throws IOException {
        // 用 GoodsController 的真实 @OpLog 作为「旧形态样本」：检测算子必须命中
        String legacySample = code(MAIN_JAVA.resolve("com/sunlee/bus/controller/GoodsController.java"));
        assertTrue(legacySample.contains("@OpLog"),
                "若此处为 false，说明上面的 assertFalse(contains(\"@OpLog\")) 是恒真断言");
        // 用 OperationLogAspect 的真实同步 save 作为「主事务内写库形态」样本
        String aspect = code(MAIN_JAVA.resolve("com/sunlee/bus/config/OperationLogAspect.java"));
        assertTrue(aspect.contains("operationLogService.save(entity)"),
                "若此处为 false，说明 assemble/save 形态检测算子无效");
    }
}
