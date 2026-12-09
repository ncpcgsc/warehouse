package com.sunlee.sys.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 批量单据提交响应体（v1.8.75 / P2-1）。
 *
 * <p>用于 {@code InportController#addInportBatch} 与 {@code OutboundController#addOutboundBatch}：
 * 原实现各自拼一个 {@code LinkedHashMap}（code/msg/batchno/rows），字段名在两处重复书写，
 * 拼错不报编译错误，且两处口径可能漂移。
 *
 * <p><b>契约不变</b>：字段声明顺序与原 LinkedHashMap 的 put 顺序一致
 * （code → msg → batchno → rows），序列化结果逐字节相同；前端仍读
 * {@code res.code / res.batchno / res.rows}。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BatchSaveResult implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 结果码（200 成功；前端 request.ts 只对 code === -1 判失败） */
    private Integer code;

    /** 提示文案 */
    private String msg;

    /** 批次号（供前端按批回查明细） */
    private String batchno;

    /** 本批落库明细行数 */
    private Integer rows;
}
