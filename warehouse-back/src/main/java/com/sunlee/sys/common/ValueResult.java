package com.sunlee.sys.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 单值响应体（v1.8.75 / P2-1）。
 *
 * <p>用于替换 8 处「只回一个值却用裸 {@code Map<String,Object>}」的端点：
 * 排序码查询（部门/菜单/权限/用户）、子节点存在性判定（部门/菜单/权限）、中文转拼音。
 *
 * <p><b>契约不变</b>：序列化后仍是 {@code {"value": ...}}，与原 {@code map.put("value", x)}
 * 逐字节一致 —— 前端 {@code res.value} 读取方式无需任何改动。
 * 收益在于：字段名由编译期固定（原来拼错 key 编译不报错、运行时静默丢字段），
 * 且调用方能通过泛型看到返回值的真实类型。
 *
 * @param <T> value 的类型（Integer / Boolean / String）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ValueResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 业务值（前端统一读 res.value） */
    private T value;
}
