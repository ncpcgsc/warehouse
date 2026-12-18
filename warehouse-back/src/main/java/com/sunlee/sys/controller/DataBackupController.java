package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.BackupRestoreService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据备份与恢复：SQL 快照列表、从快照恢复。
 * 仅超级管理员(type=0) 可用（v1.8.23 起由"超管 或 系统管理员角色(rid=8)"收紧：
 * 恢复是覆盖全库的破坏性操作，系统管理员角色的授权已由
 * update_v1823_excel_backup_import.sql 撤回）。
 * 备份目录：运行目录下的 backup/（与 backup.bat、backup-on-exit.bat 一致）。
 *
 * <p><b>权限码（v1.8.28 复核，无需新增/无需迁移）</b>：
 * {@code /sys/backup/**} 已在 {@code SaTokenConfigure.ENTITY_BY_PREFIX} 中映射为实体
 * {@code backup}，再由 {@code SPECIAL_ACTIONS["backup"]} 决定动作，因此：
 * <ul>
 *   <li>{@code list} / {@code snapshots} 不含关键字 {@code restore} → 归 {@code backup:view}；</li>
 *   <li>{@code restore} / {@code restore-plan} / {@code restore-execute} 都含 {@code restore}
 *       → 归 {@code backup:restore}；</li>
 *   <li>v1.8.28 新增的 {@code snapshot-delete} 在 {@code SPECIAL_ACTIONS} 中<b>显式声明</b>为
 *       {@code backup:restore}（红线：鉴权映射不许隐式依赖 fallback ——
 *       若漏声明，通用推导会给出库中并不存在的 {@code backup:delete}，
 *       对非超管恒 403、对超管又形同虚设，两种结果都不是契约）。</li>
 * </ul>
 * 这两枚权限码已由 v1.8.23 的迁移脚本只授给超管，本版<b>不产生任何 SQL 迁移</b>。
 *
 * <p><b>v1.8.26 变化</b>：恢复相关的落库逻辑（dump/覆盖/风险拦截）全部下沉到
 * {@link BackupRestoreService}，本类只做权限、参数与响应包装；并在原
 * {@code restore} 之上新增「密码 + 一次性确认码 + 风险拦截」的三道闸门版入口
 * （{@code restore-plan} / {@code restore-execute}）。
 */
@RestController
@RequestMapping("/sys/backup")
@Slf4j
public class DataBackupController {

    @Autowired
    private BackupRestoreService backupRestoreService;

    /**
     * 列出 backup/ 下所有 .sql 备份文件（按修改时间倒序）。
     *
     * <p>响应形状保持 v1.8.23 的裸 DataGridView（前端表格直读 rows），
     * v1.8.26 起每行新增 {@code rows}/{@code risk}/{@code riskNote}/{@code kind} 等字段
     * —— 只增不改，老前端不受影响。
     */
    @RequestMapping("list")
    public DataGridView list() {
        if (!WebUtils.isSuperAdmin()) {
            return new DataGridView(0L, new ArrayList<>());
        }
        List<Map<String, Object>> rows = backupRestoreService.listSnapshots();
        return new DataGridView((long) rows.size(), rows);
    }

    /**
     * 快照列表（含内容预检与当前库对比），供「从快照恢复」卡片使用。
     *
     * <p>与 {@link #list} 的区别：这里额外把"当前库关键表行数"（{@code current}）一并返回，
     * 页面才能并排渲染"当前 2775 → 该快照 2"这种对比。
     */
    @RequestMapping("snapshots")
    public ResultObj snapshots() {
        if (!WebUtils.isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可查看备份文件");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rows", backupRestoreService.listSnapshots());
        payload.put("current", backupRestoreService.currentCounts());
        payload.put("db", backupRestoreService.loadDbConfig());
        ResultObj out = new ResultObj(Constast.OK, "查询成功");
        out.setData(payload);
        return out;
    }

    /**
     * 整理快照（v1.8.28）：删除选中的 .sql 快照文件，给只增不减的备份目录做减法。
     *
     * <p><b>权限口径</b>：{@code /sys/backup/snapshot-delete} 在
     * {@code SaTokenConfigure.SPECIAL_ACTIONS["backup"]} 中被显式映射为
     * {@code backup:restore}（与恢复同权，v1.8.23 起只授超管）——
     * 本版<b>不新增权限码、不产生任何 SQL 迁移</b>。
     * 依据：删除快照与恢复快照同属"管理可恢复点"的破坏性运维动作，
     * 且它<b>不触碰数据库</b>，风险不高于恢复；页面上的可见性
     * （{@code canRestore = hasPermission('backup:restore')}）也天然同源。
     * 若此后需单独收权，只需给它换一枚独立权限码并改这一处映射。
     *
     * @param files 待删除的快照文件名，多个用英文逗号分隔
     *              （文件名白名单 {@code [A-Za-z0-9_\-.]+\.sql} 不含逗号，分隔无歧义）
     */
    @RequestMapping("snapshot-delete")
    public ResultObj snapshotDelete(String files) {
        if (!WebUtils.isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可整理备份文件");
        }
        List<String> names = new ArrayList<>();
        if (files != null) {
            for (String s : files.split(",")) {
                names.add(s);
            }
        }
        Map<String, Object> result = backupRestoreService.deleteSnapshots(names);
        // 一份都没删掉（例如文件全被占用）时按失败返回 —— 若一律返回 OK，
        // 前端会弹"整理完成"，而备份目录其实一份没少（与红线「HTTP 200 ≠ 成功」同源）
        boolean anyDeleted = ((Number) result.getOrDefault("deletedCount", 0)).intValue() > 0;
        ResultObj out = new ResultObj(anyDeleted ? Constast.OK : Constast.ERROR,
                String.valueOf(result.get("message")));
        out.setData(result);
        return out;
    }

    /**
     * 生成恢复计划（第一道闸门）：校验登录密码 → 返回快照预检 + 一次性确认码。
     *
     * @param password 操作者本人登录密码
     * @param file     目标快照文件名（仅文件名）
     */
    @PostMapping("restore-plan")
    public ResultObj restorePlan(String password, String file) {
        if (!WebUtils.isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可恢复数据");
        }
        ResultObj out = new ResultObj(Constast.OK, "计划已生成，请在页面输入确认码");
        out.setData(backupRestoreService.buildPlan(password, file));
        return out;
    }

    /**
     * 执行恢复（第二 + 第三道闸门）：确认码一次性消费 → 恢复前强制快照 → 覆盖恢复。
     *
     * @param code    页面展示的 6 位确认码（操作者回填）
     * @param file    目标快照文件名
     * @param ackRisk 目标快照被判定为「数据大幅缩水」时必须显式确认
     */
    @PostMapping("restore-execute")
    public ResultObj restoreExecute(String code, String file, Boolean ackRisk) {
        if (!WebUtils.isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可恢复数据");
        }
        Map<String, Object> result = backupRestoreService.execute(
                code, file, Boolean.TRUE.equals(ackRisk));
        return wrap(result);
    }

    /**
     * 历史入口：从指定备份文件恢复数据库。
     *
     * <p>v1.8.26 起页面统一走 {@link #restorePlan} + {@link #restoreExecute}；
     * 本接口为兼容既有脚本与书签而保留，并补了风险拦截
     * （{@code ackRisk} 为 true 才允许恢复被判为"数据大幅缩水"的快照）。
     *
     * <p><b>v1.8.84 / P2-1：补登录密码二次校验</b>。修复前本入口是全项目唯一
     * 一条「仅凭会话即可覆盖全库」的路径 —— 超管会话被借用（未锁屏 / 被劫持）时，
     * 单次 POST 即可用任意快照覆盖生产数据，而主路径有「密码 + 一次性确认码」
     * 两道闸门。本次把密码校验下沉到 {@code restoreLegacy} 内部（与
     * {@code buildPlan} 同一个 {@code PasswordVerifyService}，口径只有一份），
     * 控制器只负责传参，不再各自判定。
     *
     * <p>契约变化：调用方必须多传一个 {@code password} 形参；缺失或不正确时
     * {@code restoreLegacy} 抛 {@code BusinessException}，走全局异常处理器返回
     * HTTP 200 + {@code code=-1} + 可读提示（与 {@code restore-plan} 密码错误
     * 完全同源）。密码走表单体、不进 query，异常日志只记 query，故不会落盘。
     * 前端 {@code restoreBackup()} 签名同步更新；页面自 v1.8.26 起已不调用本接口，
     * 故无界面回归。
     *
     * @param password 操作者本人登录密码
     * @param file     备份文件名（仅文件名，禁止路径）
     * @param ackRisk  是否已确认风险
     */
    @PostMapping("restore")
    public ResultObj restore(String password, String file, Boolean ackRisk) {
        if (!WebUtils.isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅管理员可恢复数据");
        }
        Map<String, Object> result = backupRestoreService.restoreLegacy(
                password, file, Boolean.TRUE.equals(ackRisk));
        return wrap(result);
    }

    /**
     * 恢复结果包装。
     *
     * <p><b>必须按 {@code success} 分流</b>：恢复进程退出码非 0 属于"脚本执行完了但恢复失败"，
     * 若一律返回 OK，前端会弹"恢复成功"而实际数据没回来 —— 这与本项目红线
     * 「HTTP 200 ≠ 成功」同源，故此处显式断言业务码。
     */
    private ResultObj wrap(Map<String, Object> result) {
        boolean ok = Boolean.TRUE.equals(result.get("success"));
        String msg = ok
                ? "数据恢复成功（已生成恢复前快照 " + result.get("preSnapshot") + "）"
                : String.valueOf(result.get("message"));
        ResultObj out = new ResultObj(ok ? Constast.OK : Constast.ERROR, msg);
        out.setData(result);
        if (!ok) {
            log.error("数据恢复未成功: {}", msg);
        }
        return out;
    }

}
