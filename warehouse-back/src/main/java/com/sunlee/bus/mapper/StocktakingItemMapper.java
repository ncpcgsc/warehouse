package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.StocktakingItem;
import org.apache.ibatis.annotations.Param;

public interface StocktakingItemMapper extends BaseMapper<StocktakingItem> {
    /**
     * v1.8.32 P3-5：原子 UPDATE 实盘数 —— 把 status=DRAFT 的守卫与 SET realnumber 合并为一次 SQL，
     * 杜绝「先查 status 后写入」的 TOCTOU 竞态（A 线程查通过、B 线程 submit 提交 → A 静默写入已提交单据）。
     * 受影响行=0 即判定「明细不属于该单」或「单据已提交/被并发抢占」，由调用方映射业务异常。
     *
     * @param itemId        待更新明细 id
     * @param stocktakingid 该明细所属盘点单 id（前置守卫：明细须挂该单，防止越权改他人明细）
     * @param draftStatus   守卫用 status 值（=0）
     * @param realNumber    新实盘数
     * @return 受影响行数（0=未通过守卫，1=成功）
     */
    int updateRealNumberIfDraft(@Param("itemId") Integer itemId,
                                @Param("stocktakingid") Integer stocktakingid,
                                @Param("draftStatus") Integer draftStatus,
                                @Param("realNumber") java.math.BigDecimal realNumber);
}
