package com.sunlee.bus.service;

import java.math.BigDecimal;

import com.sunlee.bus.entity.OutboundReturn;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.vo.OutboundReturnVo;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-05-01
 */
public interface IOutboundReturnService extends IService<OutboundReturn> {

    /** A-01 第二批：退库列表查询条件下沉（历史列名 outboundReturnTime 原样保留）。 */
    IPage<OutboundReturn> pageByCondition(long pageNo, long limit, OutboundReturnVo vo);

    /**
     * 对商品销售进行退货处理
     * @param id    销售单ID
     * @param number    退货数量
     * @param remark    备注
     */
    void addOutboundReturn(String id, BigDecimal number, String remark);

    /**
     * 取消销售退货（回滚库存）
     * @param id 退货单ID
     */
    void cancelOutboundReturn(Integer id);
}
