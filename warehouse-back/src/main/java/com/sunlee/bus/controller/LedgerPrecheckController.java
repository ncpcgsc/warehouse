package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.ledger.LedgerPrecheckService;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 账本重建只读预检（v1.8.66 / H-02 阶段 1）。
 *
 * <p><b>只读</b>：本类只有一个 {@code @GetMapping}，不写任何业务表，
 * 不触发覆盖导入，不消费确认码。目的是让操作者在执行破坏性导入<b>之前</b>
 * 就能看到「按完整事件口径重建会得到什么、会卡在哪里」。
 *
 * <p><b>为什么放在 bus 包</b>：{@code V1852StaticGateTest#GATE-A01} 锁死了
 * 「sys 域仅 DataExcelService 一个例外反向引用 bus」。预检服务属于账本域，
 * 放 bus 包可保持该门禁零改动，而不是为了一个新端点去放宽既有断言。
 *
 * <p><b>权限口径</b>：与 {@code /sys/excel/**}、{@code /sys/purge/**} 一致 ——
 * 整棵「备份/恢复数据」子树仅超级管理员可用；权限码 {@code ledger:precheck}
 * （sys_permission id=296）不授予任何角色。
 * 后端映射在 {@code RbacPercodeMapping.SPECIAL_ACTIONS["ledger"]} 中<b>显式声明</b>，
 * 不依赖 {@code deriveAction} 的通用 fallback。
 *
 * @author sunlee
 */
@RestController
@RequestMapping("/sys/ledger")
@Slf4j
public class LedgerPrecheckController {

    @Autowired
    private LedgerPrecheckService ledgerPrecheckService;

    /**
     * 执行账本重建只读预检。
     *
     * <p>返回 {@code pass=false} 时表示存在阻断项（未完结盘点、孤儿水位、
     * 凭证字段缺失、终态负余额、逐商品/逐仓位差异等），<b>不得</b>执行重建。
     *
     * @return 预检报告（事件计数、预计终态、差异明细、阻断项、提示项）
     */
    @GetMapping("precheck")
    public ResultObj precheck() {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行账本重建预检");
        }
        Map<String, Object> report = ledgerPrecheckService.precheck();
        boolean pass = Boolean.TRUE.equals(report.get("pass"));
        ResultObj out = new ResultObj(Constast.OK, pass ? "预检通过" : "预检未通过，请先处理阻断项");
        out.setData(report);
        Object blockers = report.get("blockers");
        int blockerCount = blockers instanceof List<?> l ? l.size() : 0;
        log.info("[账本预检] pass={} 全局事件={} 阻断项={}", pass, report.get("globalEventCount"), blockerCount);
        return out;
    }

    /**
     * 当前登录用户是否为超级管理员（{@code type=0}）。
     *
     * <p>与 {@code DataExcelController#isSuperAdmin}、
     * {@code DataBackupController#isSuperAdmin} 同口径，集中改此处需同步三处。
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
