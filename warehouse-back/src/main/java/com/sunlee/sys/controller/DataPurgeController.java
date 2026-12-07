package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.DataPurgeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「清空数据」控制器（v1.8.24 新增）：挂在「备份/恢复数据」页面内，
 * 与 Excel 备份/导入（{@link DataExcelController}）、SQL 恢复
 * （{@link DataBackupController}）并列，共用同一套超管 + 二次密码安全口径。
 *
 * <p><b>权限口径</b>：本类所有接口仅超级管理员（{@code sys_user.type=0}）可用。
 * 权限码 290 {@code purge:view}（查看连接配置 / 生成计划）、
 * 291 {@code purge:execute}（执行清空）均只授超管，见
 * {@code mysql/update_v1824_data_purge_page.sql}。
 *
 * <p><b>两道闸门</b>（与 {@link DataPurgeService} 的设计对应）：
 * <ol>
 *   <li>{@code /sys/purge/plan}：要求输入登录密码，校验通过才生成一次性确认码；</li>
 *   <li>{@code /sys/purge/execute}：要求回填该确认码，且强制先做全库快照。</li>
 * </ol>
 */
@RestController
@RequestMapping("/sys/purge")
@Slf4j
public class DataPurgeController {

    @Autowired
    private DataPurgeService dataPurgeService;

    /**
     * 查看数据库连接配置（只读，密码脱敏）+ 待清空表清单与当前行数。
     *
     * <p>页面打开时即调用，用于把"当前连的是哪个库"明确展示出来——
     * 清空类操作最怕的就是"连错了库还在猛点确认"。
     *
     * <p>返回结构：{@code data.db}（连接配置）、{@code data.tables}（表名+中文名+当前行数）。
     */
    @RequestMapping("config")
    public ResultObj config() {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可查看数据库配置");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("db", dataPurgeService.loadDbConfig());
        payload.put("targets", dataPurgeService.describeTargets());
        ResultObj out = new ResultObj(Constast.OK, "查询成功");
        out.setData(payload);
        return out;
    }

    /**
     * 生成清空计划：校验登录密码 → 返回一次性确认码 + 表清单 + 当前行数。
     *
     * @param password 操作者本人登录密码
     */
    @RequestMapping("plan")
    public ResultObj plan(String password) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行清空数据");
        }
        ResultObj out = new ResultObj(Constast.OK, "计划已生成，请在页面输入确认码");
        out.setData(dataPurgeService.buildPlan(password));
        return out;
    }

    /**
     * 执行<b>选择性</b>清空（v1.8.41）。确认码一次性消费；快照失败即中止。
     *
     * @param code    页面展示的 6 位确认码（操作者回填）
     * @param targets 逗号分隔的清除目标 key（inport/sales/goods/provider/customer）
     */
    @PostMapping("execute")
    public ResultObj execute(String code, String targets) {
        if (!isSuperAdmin()) {
            return new ResultObj(Constast.ERROR, "权限不足，仅超级管理员可执行清空数据");
        }
        java.util.List<String> targetList = new java.util.ArrayList<>();
        if (targets != null && !targets.trim().isEmpty()) {
            for (String t : targets.split(",")) {
                if (t != null && !t.trim().isEmpty()) {
                    targetList.add(t.trim());
                }
            }
        }
        ResultObj out = new ResultObj(Constast.OK, "清空完成");
        out.setData(dataPurgeService.execute(code, targetList));
        return out;
    }

    /** 仅超级管理员（与 DataExcelController / DataBackupController 完全一致） */
    private boolean isSuperAdmin() {
        User user = WebUtils.currentUserOrNull();
        return user != null && user.getType() != null
                && user.getType().equals(Constast.USER_TYPE_SUPER);
    }
}
