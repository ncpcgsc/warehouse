package com.sunlee.sys.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 存在性判定响应体（v1.8.75 / P2-1）。
 *
 * <p>用于 {@code GoodsController#checkProductCode}：原实现返回裸 Map
 * {@code {"exists": true/false}}，字段名拼错编译期不报错。
 *
 * <p><b>契约不变</b>：序列化后仍为 {@code {"exists": ...}} —— Lombok 对
 * {@code boolean exists} 生成 {@code isExists()}，Jackson 据此输出键名 {@code exists}。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExistsResult implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 是否已存在（前端读 res.exists） */
    private boolean exists;
}
