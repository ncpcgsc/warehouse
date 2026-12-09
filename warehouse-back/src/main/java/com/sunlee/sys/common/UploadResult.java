package com.sunlee.sys.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 文件上传响应体（v1.8.75 / P2-1）。
 *
 * <p>用于 {@code FileController#uploadFile}：原实现返回裸 Map {@code {"path": "yyyy-MM-dd/xxx_temp"}}。
 *
 * <p><b>契约不变</b>：序列化后仍为 {@code {"path": ...}}，前端图片回填逻辑零改动。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UploadResult implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 临时文件相对路径（日期目录/文件名_temp），后续由图片服务重命名落位 */
    private String path;
}
