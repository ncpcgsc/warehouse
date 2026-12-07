package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.DataExcelService;
import com.sunlee.sys.service.OneTimeCodeService;
import com.sunlee.sys.service.PasswordVerifyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Excel 数据备份 / 导入（与 {@link DataBackupController} 的 SQL 备份恢复互补：
 * 那边是 .sql 快照，这边是 .xlsx 全量业务数据，供业务人员离线留存与跨环境搬迁）。
 *
 * <p><b>权限口径（v1.8.23 起收紧为超级管理员专属）</b>：本类所有接口仅超级管理员
 * （{@code sys_user.type=0}，持 {@code *:*}）可用——备份/导入是破坏性数据操作，
 * 系统管理员角色(rid=8)的授权已于 update_v1823_excel_backup_import.sql 撤回。
 * 菜单「备份/恢复数据」同样只对超管可见（超管登录时自动获得全部菜单）。
 *
 * <p><b>响应约定</b>：导出遇"当日备份已存在"时返回 code=200 + {@code data.exists=true}
 * （非错误态，交前端二次确认是否覆盖），确认后带 {@code force=true} 重调；
 * 其余失败走 {@code BusinessException} → 全局异常处理返回 code=-1 + 可读原因。
 */
@RestController
@RequestMapping("/sys/excel")
@Slf4j
public class DataExcelController {

    @Autowired
    private DataExcelService dataExcelService;

    @Autowired
    private PasswordVerifyService passwordVerifyService;

    @Autowired
    private OneTimeCodeService oneTimeCodeService;

    /**
     * 高危操作前的「再次输入登录密码」二次验证。
     *
     * <p>校验当前会话本人的密码（不信任任何前端传来的账号信息），通过后由前端
     * 在页面内存中标记"已验证"，直至刷新页面；刷新后重新验证。
     * 验证接口本身也要求超管（非超管连菜单都不可见，此处双保险）。
     */
    @RequestMapping("verify")
    public ResultObj verify(String password) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行数据备份/恢复操作");
        }
        if (password == null || password.isEmpty()) {
            return new ResultObj(Constast.ERROR, "请输入登录密码");
        }
        if (!passwordVerifyService.matchesCurrentUser(password)) {
            log.warn("[Excel备份] 二次密码验证失败（非超管或密码错误）");
            return new ResultObj(Constast.ERROR, "登录密码不正确，请重新输入");
        }
        return new ResultObj(Constast.OK, "验证通过");
    }

    /**
     * 导出全部业务数据为 Excel 备份。
     *
     * @param force 当日备份已存在时是否覆盖（缺省 false → 返回 exists=true 交前端确认）
     */
    @RequestMapping("export")
    public ResultObj export(Boolean force) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行数据备份");
        }
        Map<String, Object> r = dataExcelService.export(Boolean.TRUE.equals(force));
        boolean exists = Boolean.TRUE.equals(r.get("exists"));
        boolean written = Boolean.TRUE.equals(r.get("overwrite"));
        ResultObj out = new ResultObj(Constast.OK,
                exists && !written ? "当日备份文件已存在，确认覆盖吗？" : "备份成功");
        out.setData(r);
        log.info("[Excel备份] export force={} -> exists={} file={}",
                force, exists, r.get("file"));
        return out;
    }

    /**
     * 生成导入计划（第一道闸门）：校验登录密码后签发一次性确认码。
     * 与 purge/restore 一致，确认码只在服务端生成并由执行端点消费，不能由前端自证。
     */
    @PostMapping("import-plan")
    public ResultObj importPlan(String password) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行数据导入");
        }
        if (password == null || password.isEmpty()) {
            return new ResultObj(Constast.ERROR, "请输入登录密码");
        }
        if (!passwordVerifyService.matchesCurrentUser(password)) {
            return new ResultObj(Constast.ERROR, "登录密码不正确，请重新输入");
        }
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            return new ResultObj(Constast.ERROR, "登录状态已失效，请重新登录后再试");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("confirmCode", oneTimeCodeService.issue(OneTimeCodeService.SCOPE_IMPORT, user.getId()));
        payload.put("expireSeconds", OneTimeCodeService.CODE_TTL_SECONDS);
        ResultObj out = new ResultObj(Constast.OK, "确认码已生成，请在页面回填后执行导入");
        out.setData(payload);
        return out;
    }

    /**
     * 从固定路径读取 Excel 并<b>覆盖</b>写入系统（破坏性操作）。
     * 执行前必须消费一次性确认码；导入前自动生成 SQL 快照，失败即中止，不产生脏数据。
     */
    @PostMapping("import")
    public ResultObj importData(String code) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行数据导入");
        }
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            return new ResultObj(Constast.ERROR, "登录状态已失效，请重新登录后再试");
        }
        // v1.8.53 / S-02：确认码移到维护闸门内消费（见 DataExcelService#importData(Runnable)）。
        // 抢锁失败时 runExclusive 直接抛异常，此回调不会执行，确认码保持有效。
        Map<String, Object> r = dataExcelService.importData(() ->
                oneTimeCodeService.consume(OneTimeCodeService.SCOPE_IMPORT, user.getId(), code));
        ResultObj out = new ResultObj(Constast.OK, "导入完成");
        out.setData(r);
        return out;
    }

    /**
     * 当前登录用户是否为超级管理员（{@code type=0}）。
     *
     * <p>v1.8.23 起由"超管 或 系统管理员角色(rid=8)"收紧为<b>仅超管</b>：
     * 备份/恢复/导入均为破坏性数据操作，按最小权限原则只保留给超管。
     * 与 {@code DataBackupController#isSuperAdmin} 同口径，集中改此处需同步两处。
     */
    private boolean isSuperAdmin() {
        try {
            User user = WebUtils.currentUserOrNull();
            return user != null && user.getType() != null
                    && user.getType().equals(Constast.USER_TYPE_SUPER);
        } catch (Exception e) {
            log.warn("isSuperAdmin 校验异常", e);
            return false;
        }
    }
}
