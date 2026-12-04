package com.sunlee.sys.common;

import java.lang.annotation.*;

/**
 * 操作日志注解。标注在 Controller 方法上即可自动记录操作日志，
 * 替代各处重复的 new OperationLog(...) + logService.save(...) 样板代码。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OpLog {
    /** 操作模块（如"入库管理""出库管理"） */
    String module();
    /** 操作类型（如"添加""修改""删除""导入""导出"） */
    String type();
    /** 操作描述，支持 SpEL 表达式，如 "'删除入库单#' + #id" */
    String desc() default "";
    /** 方法参数名（与 desc 中的 SpEL 变量对应） */
    String[] paramNames() default {};
}
