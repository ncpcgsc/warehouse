package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口级鉴权 percode 推导回归测试。
 *
 * <p><b>为什么必须锁死</b>：{@link SaTokenConfigure#deriveRequiredPercode(String, String)} 是
 * RBAC 接口拦截的唯一判定依据，推导结果一旦与 {@code sys_permission.percode} 中实际存在的码错位，
 * 会同时产生两类线上缺陷（v1.4.6 修复）：
 * <ul>
 *   <li><b>功能不可用</b>：{@code /requisition/addRequisition} 曾推导为 {@code requisition:create}
 *       （库中并无该码），导致领料员与库管员提交申请单都被拒，只剩超管可用；</li>
 *   <li><b>越权</b>：{@code /requisition/confirmRequisition} 曾推导为 {@code requisition:view}，
 *       持"查看"权限的部门领料员即可确认出库并扣减库存；
 *       {@code /stocktaking/auditStocktaking}、{@code /transfer/executeTransfer} 同类问题。</li>
 * </ul>
 * 本测试为纯逻辑测试（不加载 Spring 上下文、不依赖数据库），可直接跑在 CI 中。
 *
 * <p>期望值来源：{@code mysql/update_requisition.sql}、{@code mysql/update_transfer_stocktaking.sql}
 * 与 {@code warehouse.sql} 中 {@code sys_permission} 的 percode 实际取值。
 */
class SaTokenConfigurePercodeTest {

    private final SaTokenConfigure configure = new SaTokenConfigure();

    // ===================== 出库申请：必须与实际权限码逐一对齐 =====================

    @Test
    @DisplayName("出库申请：提交应要求 requisition:apply（库中无 requisition:create）")
    void requisitionAddDerivesApply() {
        assertEquals("requisition:apply", configure.deriveRequiredPercode("/requisition/addRequisition", "POST"));
    }

    @Test
    @DisplayName("出库申请：确认出库应要求 requisition:confirm（不得退化为 view 导致越权）")
    void requisitionConfirmDerivesConfirm() {
        assertEquals("requisition:confirm", configure.deriveRequiredPercode("/requisition/confirmRequisition", "POST"));
    }

    @Test
    @DisplayName("出库申请：驳回应要求 requisition:reject（不得退化为 view 导致越权）")
    void requisitionRejectDerivesReject() {
        assertEquals("requisition:reject", configure.deriveRequiredPercode("/requisition/rejectRequisition", "POST"));
    }

    @Test
    @DisplayName("出库申请：删除/查询保持原有推导结果不变")
    void requisitionCrudUnchanged() {
        assertEquals("requisition:delete", configure.deriveRequiredPercode("/requisition/deleteRequisition", "POST"));
        assertEquals("requisition:view", configure.deriveRequiredPercode("/requisition/loadAllRequisition", "GET"));
        assertEquals("requisition:view", configure.deriveRequiredPercode("/requisition/loadItemsBatch", "GET"));
    }

    // ===================== 调拨 =====================

    @Test
    @DisplayName("调拨：审核执行应要求 transfer:execute（真实移库，绝不能放行给任意登录用户）")
    void transferExecuteDerivesExecute() {
        assertEquals("transfer:execute", configure.deriveRequiredPercode("/transfer/executeTransfer", "POST"));
    }

    @Test
    @DisplayName("调拨：驳回/发起/删除/查询推导结果")
    void transferOtherActions() {
        assertEquals("transfer:reject", configure.deriveRequiredPercode("/transfer/rejectTransfer", "POST"));
        assertEquals("transfer:create", configure.deriveRequiredPercode("/transfer/addTransfer", "POST"));
        assertEquals("transfer:delete", configure.deriveRequiredPercode("/transfer/deleteTransfer", "POST"));
        assertEquals("transfer:view", configure.deriveRequiredPercode("/transfer/loadAllTransfer", "GET"));
    }

    // ===================== 盘点 =====================

    @Test
    @DisplayName("盘点：审核调账应要求 stocktaking:adjust（库中无 stocktaking:audit）")
    void stocktakingAuditDerivesAdjust() {
        assertEquals("stocktaking:adjust", configure.deriveRequiredPercode("/stocktaking/auditStocktaking", "POST"));
    }

    @Test
    @DisplayName("盘点：提交/作废/发起/录入/删除/查询推导结果")
    void stocktakingOtherActions() {
        assertEquals("stocktaking:submit", configure.deriveRequiredPercode("/stocktaking/submitStocktaking", "POST"));
        assertEquals("stocktaking:void", configure.deriveRequiredPercode("/stocktaking/voidStocktaking", "POST"));
        assertEquals("stocktaking:create", configure.deriveRequiredPercode("/stocktaking/addStocktaking", "POST"));
        assertEquals("stocktaking:update", configure.deriveRequiredPercode("/stocktaking/updateRealNumber", "POST"));
        assertEquals("stocktaking:delete", configure.deriveRequiredPercode("/stocktaking/deleteStocktaking", "POST"));
        assertEquals("stocktaking:view", configure.deriveRequiredPercode("/stocktaking/loadAllStocktaking", "GET"));
        assertEquals("stocktaking:view", configure.deriveRequiredPercode("/stocktaking/loadStocktakingItems", "GET"));
    }

    // ===================== 数据恢复（前缀映射路径） =====================

    @Test
    @DisplayName("数据恢复：restore 应要求 backup:restore，不能退化为 backup:view")
    void backupRestoreDerivesRestore() {
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore", "POST"));
        assertEquals("backup:view", configure.deriveRequiredPercode("/sys/backup/list", "GET"));
    }

    // ===================== v1.8.26：从快照恢复（三道闸门） =====================

    @Test
    @DisplayName("从快照恢复：plan/execute 必须要求 backup:restore，不得退化为 backup:view")
    void restorePlanAndExecuteRequireRestore() {
        // 依据：SPECIAL_ACTIONS["backup"] 的 "restore" 关键词按子串命中，
        // restore-plan / restore-execute 都含该子串 → backup:restore。
        // 持 backup:view 的账号只能看列表，不能发起覆盖全库的恢复。
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore-plan", "POST"));
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore-execute", "POST"));
        assertNotEquals(configure.deriveRequiredPercode("/sys/backup/snapshots", "GET"),
                configure.deriveRequiredPercode("/sys/backup/restore-execute", "POST"),
                "「看快照列表」与「执行恢复」必须是两个权限点，否则只读角色也能恢复");
    }

    @Test
    @DisplayName("从快照恢复：snapshots 走显式声明的 backup:view（不再依赖 fallback 兜底）")
    void snapshotsDerivesViewExplicitly() {
        // v1.8.26 在 SPECIAL_ACTIONS["backup"] 里显式登记 snapshots→view：
        // 该路径不含 "restore" 子串，本次修改前是靠 fallback 得到 view 的 ——
        // 显式化之后，即便将来调整「restore 关键词」的匹配范围，列表接口也不会被误判。
        assertEquals("backup:view", configure.deriveRequiredPercode("/sys/backup/snapshots", "GET"));
    }

    @Test
    @DisplayName("从快照恢复：新增 snapshots 声明不得影响既有的 list 推导（零回归）")
    void snapshotsMappingDoesNotAffectList() {
        assertEquals("backup:view", configure.deriveRequiredPercode("/sys/backup/list", "GET"));
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore", "POST"));
    }

    // ===================== v1.8.28：整理快照（删除）纳入 RBAC =====================

    @Test
    @DisplayName("★ 整理快照：snapshot-delete 必须显式映射为 backup:restore，不得落到库中不存在的 backup:delete")
    void snapshotDeleteRequiresRestore() {
        // 若漏声明，通用 CRUD 推导会命中 "delete" → backup:delete，而库中并无此权限码：
        // 非超管恒 403（功能不可用），超管靠 *:* 放行 —— 等于把鉴权结果交给
        // "库里恰好没有这个码"这一偶然事实。必须显式声明。
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/snapshot-delete", "POST"));
        assertNotEquals("backup:delete", configure.deriveRequiredPercode("/sys/backup/snapshot-delete", "POST"));
    }

    @Test
    @DisplayName("整理快照：新增删除端点不得改变 snapshots/list/restore 的既有推导（零回归）")
    void snapshotDeleteDoesNotAffectExisting() {
        assertEquals("backup:view", configure.deriveRequiredPercode("/sys/backup/snapshots", "GET"));
        assertEquals("backup:view", configure.deriveRequiredPercode("/sys/backup/list", "GET"));
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore-plan", "POST"));
        assertEquals("backup:restore", configure.deriveRequiredPercode("/sys/backup/restore-execute", "POST"));
    }

    @Test
    @DisplayName("整理快照：带查询串（files 参数）不影响推导")
    void snapshotDeleteQueryStringStripped() {
        assertEquals("backup:restore",
                configure.deriveRequiredPercode("/sys/backup/snapshot-delete?files=a.sql,b.sql", "POST"));
    }

    // ===================== v1.8.23：Excel 数据备份/导入纳入 RBAC =====================

    @Test
    @DisplayName("Excel 备份导入：/sys/excel/** 必须纳入 RBAC，export/import 不得退化为 view（库中无 excel:view）")
    void excelEndpointsRbacEnforced() {
        // 修复前：/sys/excel 与 /sys/backup 同挂在 /sys 前缀下，seg[1]="sys" 不在白名单
        // → 整条 fail-open；且 export/import 无 CRUD 关键词，即使纳白名单也会 fallback 成
        // excel:view（库中无此码）→ 非超管恒 403。故前缀映射 + 特殊动作两处都要登记。
        assertEquals("excel:export", configure.deriveRequiredPercode("/sys/excel/export", "POST"));
        assertEquals("excel:import", configure.deriveRequiredPercode("/sys/excel/import", "POST"));
        // 「再次输入登录密码」二次验证接口，单独成码（v1.8.23）
        assertEquals("excel:verify", configure.deriveRequiredPercode("/sys/excel/verify", "POST"));
        // 导入是覆盖写库的高危动作，绝不能与备份导出共用权限点
        assertNotEquals(configure.deriveRequiredPercode("/sys/excel/export", "POST"),
                configure.deriveRequiredPercode("/sys/excel/import", "POST"));
    }

    @Test
    @DisplayName("Excel 备份导入：带查询串（force 参数）不影响推导")
    void excelQueryStringStripped() {
        assertEquals("excel:export",
                configure.deriveRequiredPercode("/sys/excel/export?force=true", "POST"));
        assertEquals("excel:import",
                configure.deriveRequiredPercode("/sys/excel/import?x=1", "POST"));
    }

    // ===================== v1.8.24：页面内「清空数据」纳入 RBAC =====================

    @Test
    @DisplayName("清空数据：/sys/purge/** 必须纳入 RBAC，config/plan/execute 不得 fail-open")
    void purgeEndpointsRbacEnforced() {
        // 与 excel 同构：/sys/purge 挂在 /sys 前缀下，seg[1]="sys" 不在白名单，
        // 不登记 ENTITY_BY_PREFIX 就会整条 fail-open（任意登录用户可清空全库）。
        assertEquals("purge:view", configure.deriveRequiredPercode("/sys/purge/config", "GET"));
        // plan（生成一次性确认码）与 execute（执行清空）都是高危流程组成部分，统一要求 execute 权限码
        assertEquals("purge:execute", configure.deriveRequiredPercode("/sys/purge/plan", "POST"));
        assertEquals("purge:execute", configure.deriveRequiredPercode("/sys/purge/execute", "POST"));
        // 「查看配置」与「执行清空」必须是两个权限点：否则只读角色也能清库
        assertNotEquals(configure.deriveRequiredPercode("/sys/purge/config", "GET"),
                configure.deriveRequiredPercode("/sys/purge/execute", "POST"));
    }

    @Test
    @DisplayName("清空数据：带查询串不影响推导")
    void purgeQueryStringStripped() {
        assertEquals("purge:view",
                configure.deriveRequiredPercode("/sys/purge/config?t=1", "GET"));
        assertEquals("purge:execute",
                configure.deriveRequiredPercode("/sys/purge/execute?code=123456", "POST"));
    }

    // ===================== 既有实体回归：推导结果必须与修复前完全一致 =====================

    @Test
    @DisplayName("既有实体：通用 CRUD 推导结果保持不变")
    void existingEntitiesUnchanged() {
        assertEquals("user:update", configure.deriveRequiredPercode("/user/updateUser", "POST"));
        assertEquals("user:view", configure.deriveRequiredPercode("/user/loadAllUser", "GET"));
        assertEquals("user:resetPwd", configure.deriveRequiredPercode("/user/resetPwd/5", "POST"));
        assertEquals("goods:create", configure.deriveRequiredPercode("/goods/addGoods", "POST"));
        assertEquals("goods:delete", configure.deriveRequiredPercode("/goods/deleteGoods", "DELETE"));
        assertEquals("goods:view", configure.deriveRequiredPercode("/goods/loadAllGoods", "GET"));
        assertEquals("customer:delete", configure.deriveRequiredPercode("/customer/deleteCustomer", "DELETE"));
        assertEquals("customer:create", configure.deriveRequiredPercode("/customer/addCustomer", "POST"));
        assertEquals("provider:update", configure.deriveRequiredPercode("/provider/updateProvider", "POST"));
        assertEquals("dept:delete", configure.deriveRequiredPercode("/dept/deleteDept", "POST"));
        assertEquals("permission:delete", configure.deriveRequiredPercode("/permission/deletePermission", "POST"));
        // cache 模块已于 v1.8.30 整模块下线（Controller/白名单/前端路由一并移除）：
        // /cache/** 不再有端点，也就不该再有任何鉴权映射 —— 推导结果必须为 null（放行且无 percode），
        // 而不是推导出 cache:syncCache / cache:removeAllCache 这两个**库中已不存在的**权限码
        // （红线 49：鉴权结果不能交给"库里恰好没有这个码"这一偶然事实）。
        assertNull(configure.deriveRequiredPercode("/cache/syncCache", "GET"));
        assertNull(configure.deriveRequiredPercode("/cache/removeAllCache", "GET"));
        assertNull(configure.deriveRequiredPercode("/cache/loadAllCache", "GET"));
        // 未识别关键词的只读/初始化接口得到 view，与原实现一致
        assertEquals("user:view", configure.deriveRequiredPercode("/user/initRoleByUserId", "GET"));
        assertEquals("role:view", configure.deriveRequiredPercode("/role/initPermissionByRoleId", "GET"));
    }

    // ===================== 未纳入白名单的实体：fail-open（返回 null） =====================

    @Test
    @DisplayName("未纳入 RBAC 白名单的实体仍返回 null（放行 + WARN），避免新增拦截导致功能不可用")
    void unmappedEntitiesRemainOpen() {
        // 2026-10-14（v1.8.29）：category 原在本方法中断言"无 percode，须保持放行"，
        // 该断言本身已被本轮修复推翻 —— 实测 qa_keeper1（rid=9，连 goods:view 都没有）
        // 调 updateCategory 返回"修改成功"，即 /category/** 五接口（含三个写接口）
        // 对任意登录用户 fail-open。现 category 已纳入白名单、权限码
        // category:view/create/update/delete 由 mysql/update_v1829_category_rbac.sql
        // 补齐并授给 rid 1/4/8/11（与 goods 对齐），正向断言见 categoryRbacEnforced()。
        assertNull(configure.deriveRequiredPercode("/file/uploadFile", "POST"),
                "file 无 percode，须保持放行");
        // inventorySnapshot 的断言已在 v1.8.4 移出本方法 —— 它不再是"未纳入白名单的实体"，
        // 见 inventorySnapshotRbacEnforced()。留在这里会与新的正向断言直接冲突。
        // 更正（v1.4.8）：早前把 /operationLog/** 记为"loginfo 死项"，表述并不准确 ——
        // loginfo 实体本身是<b>有效</b>的（服务于 LoginfoController 的 /loginfo/**，
        // 走 info:view / info:delete / info:batchdelete），真正漏配的是新接口 /operationLog/**。
        // 该漏配已通过 ENTITY_BY_PREFIX 修复，断言移至 operationLogEndpointsEnforceInfoView()。
    }

    // ===================== v1.8.29：备件分类纳入 RBAC（越权修复） =====================

    @Test
    @DisplayName("★ 分类：/category/** 必须纳入 RBAC，四个 CRUD 端点各自对应独立权限码")
    void categoryRbacEnforced() {
        // 修复前：category 不在 PERMISSIONED_ENTITIES → deriveRequiredPercode 返回 null
        // → 整条 fail-open。实测 qa_keeper1（rid=9）调 updateCategory 返回"修改成功"，
        // 即任意登录用户可增删改备件分类（商品下拉的数据源）。
        // 权限码来源：mysql/update_v1829_category_rbac.sql（id 292~295，type='permission'，
        // 挂在商品管理菜单下），授权 rid 1/4/8/11（view）/ 1/4/8（create/update/delete）。
        assertEquals("category:view",
                configure.deriveRequiredPercode("/category/loadAllCategory", "GET"),
                "分类列表是商品/入库/出库页下拉的数据源，view 必须存在且被授给能管商品的角色");
        assertEquals("category:create",
                configure.deriveRequiredPercode("/category/addCategory", "POST"));
        assertEquals("category:update",
                configure.deriveRequiredPercode("/category/updateCategory", "POST"),
                "updateCategory 是实测越权的写接口，绝不允许退化为 view");
        assertEquals("category:delete",
                configure.deriveRequiredPercode("/category/deleteCategory", "DELETE"));
        // 下拉专用接口同样只读
        assertEquals("category:view",
                configure.deriveRequiredPercode("/category/loadAllCategoryForSelect", "GET"));
    }

    @Test
    @DisplayName("分类：读与写必须是不同权限点，否则只读角色也能改分类")
    void categoryReadWriteAreDistinct() {
        assertNotEquals(configure.deriveRequiredPercode("/category/loadAllCategory", "GET"),
                configure.deriveRequiredPercode("/category/updateCategory", "POST"));
        assertNotEquals(configure.deriveRequiredPercode("/category/loadAllCategory", "GET"),
                configure.deriveRequiredPercode("/category/deleteCategory", "DELETE"));
        assertNotEquals(configure.deriveRequiredPercode("/category/addCategory", "POST"),
                configure.deriveRequiredPercode("/category/deleteCategory", "DELETE"));
    }

    @Test
    @DisplayName("分类：实体大小写不敏感，且不得影响其它实体的既有推导（零回归）")
    void categoryCaseInsensitiveAndNoRegression() {
        assertEquals("category:view",
                configure.deriveRequiredPercode("/Category/loadAllCategory", "GET"));
        assertEquals("category:update",
                configure.deriveRequiredPercode("/CATEGORY/updateCategory", "POST"));
        // goods/provider 等主数据实体推导结果保持不变
        assertEquals("goods:view", configure.deriveRequiredPercode("/goods/loadAllGoods", "GET"));
        assertEquals("provider:view", configure.deriveRequiredPercode("/provider/loadAllProvider", "GET"));
    }

    // ===================== v1.4.8：操作日志纳入 info:* 校验 =====================

    @Test
    @DisplayName("操作日志：/operationLog/** 必须走 info:view，与 /loginfo/** 口径一致")
    void operationLogEndpointsEnforceInfoView() {
        // 修复前：seg[1] = "operationlog" 不在白名单 → 返回 null → fail-open 放行，
        // 任意登录用户可读取全系统审计日志（前端 /system/operation-log 也漏配 ROUTE_PERMISSION）
        assertEquals("info:view",
                configure.deriveRequiredPercode("/operationLog/loadAllOperationLog", "GET"));
        // 路径大小写可能变化，匹配必须大小写不敏感；但 percode 前缀仍须是 info:（不是 loginfo:）
        assertEquals("info:view",
                configure.deriveRequiredPercode("/OperationLog/loadAllOperationLog", "POST"));
    }

    @Test
    @DisplayName("登录日志：/loginfo/** 的 info:* 推导保持不变（不得因本次改造回归）")
    void loginfoEndpointsUnchanged() {
        assertEquals("info:view",
                configure.deriveRequiredPercode("/loginfo/loadAllLoginfo", "GET"));
        assertEquals("info:delete",
                configure.deriveRequiredPercode("/loginfo/deleteLoginfo", "POST"));
        // 通用关键词顺序保证 batchDelete 先于 delete 命中，否则会退化成 info:delete
        assertEquals("info:batchdelete",
                configure.deriveRequiredPercode("/loginfo/batchDeleteLoginfo", "POST"));
    }

    // ===================== v1.4.7：退库模块白名单死项修复 =====================

    @Test
    @DisplayName("退库：camelCase 实体必须真正纳入 RBAC（原先大小写不匹配导致整模块静默放行）")
    void outboundReturnRbacEnforced() {
        assertEquals("outboundReturn:view",
                configure.deriveRequiredPercode("/outboundReturn/loadAllOutboundReturn", "GET"));
        assertEquals("outboundReturn:create",
                configure.deriveRequiredPercode("/outboundReturn/addOutboundReturn", "POST"));
        // 撤销退库会原子扣减库存，必须要求独立权限码，不能与"查看退库"共用
        // （原先推导为 outboundReturn:view，等于给只读角色发扣库存能力）
        assertEquals("outboundReturn:cancel",
                configure.deriveRequiredPercode("/outboundReturn/cancelOutboundReturn", "POST"));
    }

    // ===================== v1.4.7：批量导入独立权限码 =====================

    @Test
    @DisplayName("批量导入：4 个导入接口必须要求 <entity>:import，不得退化为 view")
    void importEndpointsDeriveImport() {
        assertEquals("goods:import", configure.deriveRequiredPercode("/goods/importGoods", "POST"));
        assertEquals("provider:import", configure.deriveRequiredPercode("/provider/importProvider", "POST"));
        assertEquals("inport:import", configure.deriveRequiredPercode("/inport/importInport", "POST"));
        assertEquals("outbound:import", configure.deriveRequiredPercode("/outbound/importOutbound", "POST"));
    }

    @Test
    @DisplayName("批量导入：同实体其它接口的推导结果不受新增映射影响（零回归）")
    void importDoesNotAffectSiblingEndpoints() {
        assertEquals("goods:create", configure.deriveRequiredPercode("/goods/addGoods", "POST"));
        assertEquals("goods:update", configure.deriveRequiredPercode("/goods/updateGoods", "POST"));
        assertEquals("goods:view", configure.deriveRequiredPercode("/goods/loadAllGoods", "GET"));
        assertEquals("provider:view", configure.deriveRequiredPercode("/provider/loadAllProvider", "GET"));
        assertEquals("inport:create", configure.deriveRequiredPercode("/inport/addInport", "POST"));
        assertEquals("outbound:view", configure.deriveRequiredPercode("/outbound/loadAllOutbound", "GET"));
    }

    @Test
    @DisplayName("大小写不敏感匹配：路径大小写任意，但 percode 必须回填白名单中的规范写法")
    void entityMatchIsCaseInsensitive() {
        // 这是 v1.4.7 修复的核心：查表用小写键，拼 percode 用规范名，
        // 从而与 sys_permission 中既有的 outboundReturn:view 大小写完全一致
        assertEquals("outboundReturn:view",
                configure.deriveRequiredPercode("/OUTBOUNDRETURN/loadAllOutboundReturn", "GET"));
        assertEquals("goods:view", configure.deriveRequiredPercode("/Goods/loadAllGoods", "GET"));
        assertEquals("stocktaking:view",
                configure.deriveRequiredPercode("/Stocktaking/loadAllStocktaking", "GET"));
        assertEquals("outboundReturn:create",
                configure.deriveRequiredPercode("/OutboundReturn/addOutboundReturn", "POST"));
    }

    @Test
    @DisplayName("带查询串的路径仍能正确推导")
    void queryStringIsStripped() {
        assertEquals("requisition:confirm",
                configure.deriveRequiredPercode("/requisition/confirmRequisition?id=12", "POST"));
        assertEquals("stocktaking:adjust",
                configure.deriveRequiredPercode("/stocktaking/auditStocktaking?id=3&x=1", "POST"));
        assertEquals("goods:import",
                configure.deriveRequiredPercode("/goods/importGoods?force=true", "POST"));
    }

    // v1.8.6：月度盘存模块下线，原 monthlyStocktake 六断言（generate/confirm/export/update/delete/view）
    // 与大小写回填断言随 SPECIAL_ACTIONS/白名单条目一起删除。
    // 未识别实体走「未纳入白名单 → 默认放行」分支，与 FIFO 下线（v1.8.0 stockBatch）同口径。

    // ===================== v1.8.4：库存快照纳入 RBAC（P3-8 / P2-9） =====================

    @Test
    @DisplayName("库存快照：/inventorySnapshot/** 必须纳入 RBAC，写接口不得退化为 view（P3-8）")
    void inventorySnapshotRbacEnforced() {
        // 修复前：inventorySnapshot 不在 PERMISSIONED_ENTITIES 中 → deriveRequiredPercode
        // 返回 null → fail-open 放行，任意登录用户可调用 generateSnapshot 写库。
        // 本断言的存在本身就是回归保护：一旦有人把实体从白名单移走，这里会因返回 null 而失败。
        assertEquals("inventorySnapshot:create",
                configure.deriveRequiredPercode("/inventorySnapshot/generateSnapshot", "POST"),
                "生成快照是写库接口，必须要求 :create；退化为 view 等于给只读角色发写权限");
        assertEquals("inventorySnapshot:export",
                configure.deriveRequiredPercode("/inventorySnapshot/exportSnapshot", "GET"),
                "导出快照导全表含单价/供应商，必须独立成码而非与查看共用");
        assertEquals("inventorySnapshot:view",
                configure.deriveRequiredPercode("/inventorySnapshot/loadAll", "GET"));
        assertEquals("inventorySnapshot:view",
                configure.deriveRequiredPercode("/inventorySnapshot/loadAllDates", "GET"));
    }

    @Test
    @DisplayName("库存快照：实体大小写不敏感，回填规范写法 inventorySnapshot（避免 percode 恒判无权限）")
    void inventorySnapshotEntityCaseInsensitive() {
        // camelCase 实体若不回填规范名，会拼出 inventorysnapshot:view 这种库中不存在的码，
        // 结果从"越权放行"变成"连超管以外都无法访问"—— 与 v1.4.7 outboundReturn 同类。
        assertEquals("inventorySnapshot:view",
                configure.deriveRequiredPercode("/InventorySnapshot/loadAll", "GET"));
        assertEquals("inventorySnapshot:create",
                configure.deriveRequiredPercode("/INVENTORYSNAPSHOT/generateSnapshot", "POST"));
    }

    // ===================== admin-only 边界匹配（批次 5 · T4） =====================

    @Test
    @DisplayName("adminOnlyMatch：/v3/api-docs 及其 .yaml、/swagger-config 变体均应命中（v1.8.49 修复漏网）")
    void adminOnlyMatchCoversApiDocsVariants() {
        assertTrue(SaTokenConfigure.adminOnlyMatch("/v3/api-docs", "/v3/api-docs"));
        assertTrue(SaTokenConfigure.adminOnlyMatch("/v3/api-docs.yaml", "/v3/api-docs"));
        assertTrue(SaTokenConfigure.adminOnlyMatch("/v3/api-docs/swagger-config", "/v3/api-docs"));
        assertTrue(SaTokenConfigure.adminOnlyMatch("/swagger-ui.html", "/swagger-ui"));
        assertTrue(SaTokenConfigure.adminOnlyMatch("/druid/index.html", "/druid"));
        assertTrue(SaTokenConfigure.adminOnlyMatch("/swagger-resources/configuration/ui", "/swagger-resources"));
    }

    @Test
    @DisplayName("adminOnlyMatch：边界感知，不得把 /druidology 误判进 /druid")
    void adminOnlyMatchRespectsBoundary() {
        assertFalse(SaTokenConfigure.adminOnlyMatch("/druidology", "/druid"));
        assertFalse(SaTokenConfigure.adminOnlyMatch("/swagger-ui-extra", "/swagger-ui"));
        assertFalse(SaTokenConfigure.adminOnlyMatch("/goods/loadAllGoods", "/druid"));
    }
}
