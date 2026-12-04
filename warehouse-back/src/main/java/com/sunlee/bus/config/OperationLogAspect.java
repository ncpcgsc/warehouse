package com.sunlee.bus.config;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.sys.common.OpLog;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.lang.reflect.Parameter;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * 操作日志 AOP 切面。
 * 拦截标注了 @OpLog 的方法，自动写入 bus_operation_log 表。
 */
@Aspect
@Component
@Slf4j
public class OperationLogAspect {

    @Autowired
    private IOperationLogService operationLogService;

    @AfterReturning("@annotation(opLog)")
    public void afterReturning(JoinPoint joinPoint, OpLog opLog) {
        try {
            OperationLog entity = new OperationLog();
            entity.setModule(opLog.module());
            entity.setType(opLog.type());
            entity.setOperatetime(new Date());

            // 操作人
            User user = WebUtils.currentUserOrNull();
            entity.setOperateperson(user != null ? user.getName() : "系统");

            // 描述（支持 SpEL 中的 #变量名 简单替换）
            entity.setDescription(buildDesc(joinPoint, opLog));

            operationLogService.save(entity);
        } catch (Exception e) {
            // 日志记录失败不应影响主业务流程
            log.warn("操作日志记录失败: module={}, type={}", opLog.module(), opLog.type(), e);
        }
    }

    /** 将 @OpLog.desc 中的 #参数名 替换为实际参数值 */
    private String buildDesc(JoinPoint joinPoint, OpLog opLog) {
        String desc = opLog.desc();
        if (desc == null || desc.isEmpty()) return "";

        String[] paramNames = opLog.paramNames();
        if (paramNames.length == 0) {
            // 未指定 paramNames 时，使用 Java 反射获取参数名（需要 -parameters 编译参数）
            MethodSignature sig = (MethodSignature) joinPoint.getSignature();
            Parameter[] params = sig.getMethod().getParameters();
            if (params.length > 0) {
                paramNames = new String[params.length];
                for (int i = 0; i < params.length; i++) {
                    paramNames[i] = params[i].getName();
                }
            }
        }

        Object[] args = joinPoint.getArgs();
        for (int i = 0; i < paramNames.length && i < args.length; i++) {
            String name = paramNames[i];
            if (name == null) continue;
            String replacement = args[i] == null ? "null" : args[i].toString();
            // 限制长度防日志膨胀
            if (replacement.length() > 200) replacement = replacement.substring(0, 200) + "...";
            desc = desc.replace("#" + name, replacement);
        }
        return desc;
    }
}
