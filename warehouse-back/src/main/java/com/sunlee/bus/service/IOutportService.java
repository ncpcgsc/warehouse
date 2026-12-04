package com.sunlee.bus.service;

import java.math.BigDecimal;

import com.sunlee.bus.entity.Outport;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.vo.OutportVo;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-04-10
 */
public interface IOutportService extends IService<Outport> {

    /** A-01 第二批：退货分页查询条件下沉（page/limit 夹紧仍留 Controller）。 */
    IPage<Outport> pageByCondition(long pageNo, long limit, OutportVo vo);

    /**
     * 对商品进货进行退货处理
     * @param id    进货单ID
     * @param number    退货数量
     * @param remark    备注
     */
    void addOutport(String id, BigDecimal number, String remark);

    /**
     * 取消进货退货（回滚库存）
     * @param id 退货单ID
     */
    void cancelOutport(Integer id);
}
