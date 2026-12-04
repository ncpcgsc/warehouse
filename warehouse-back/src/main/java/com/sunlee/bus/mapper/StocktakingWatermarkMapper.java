package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.StocktakingWatermark;

/**
 * 盘点单流水水位 Mapper（{@code bus_stocktaking_watermark}）。
 *
 * <p>与 {@code bus_stocktaking} 一对一：建单时插入快照水位，提交时回填提交水位，
 * 审核时按 ID 区间精确聚合「盘点期间净变动」。详见
 * {@link com.sunlee.bus.entity.StocktakingWatermark} 的设计说明。
 *
 * @author sunlee
 */
public interface StocktakingWatermarkMapper extends BaseMapper<StocktakingWatermark> {
}
