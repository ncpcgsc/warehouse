package com.sunlee.bus.service.impl;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.OutboundMapper;
import com.sunlee.bus.mapper.OutboundReturnMapper;
import com.sunlee.bus.service.IOutboundReturnService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.vo.OutboundReturnVo;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-05-01
 */
@Service
@Transactional
public class OutboundReturnServiceImpl extends ServiceImpl<OutboundReturnMapper, OutboundReturn> implements IOutboundReturnService {

    @Autowired
    private OutboundMapper outboundMapper;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private OutboundReturnMapper outboundReturnMapper;

    /** A-01 第二批：退库列表查询条件下沉（历史列名 outboundReturnTime 原样保留）。 */
    @Override
    public IPage<OutboundReturn> pageByCondition(long pageNo, long limit, OutboundReturnVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：客户/商品等值 + outboundReturnTime 闭区间 + 倒序。 */
    static QueryWrapper<OutboundReturn> buildCondition(OutboundReturnVo vo) {
        QueryWrapper<OutboundReturn> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getCustomerid() != null && vo.getCustomerid() != 0, "customerid", vo.getCustomerid());
            qw.eq(vo.getGoodsid() != null && vo.getGoodsid() != 0, "goodsid", vo.getGoodsid());
            // 历史字符串列名，不做 property→column 映射；禁止"顺手修正"为 salesbacktime。
            qw.ge(vo.getStartTime() != null, "outboundReturnTime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "outboundReturnTime", vo.getEndTime());
        }
        qw.orderByDesc("outboundReturnTime");
        return qw;
    }

    /**
     * 部门退库回仓：校验退库额度，原子增加商品库存并减少销售单剩余数量。
     * @param id        销售单ID
     * @param number    退库数量
     * @param remark    备注
     */
    @Override
    public void addOutboundReturn(String id, BigDecimal number, String remark) {
        if (id == null || number == null || number.signum() <= 0) {
            throw new BusinessException("退货单或数量不合法");
        }
        // 行级排他锁（SELECT ... FOR UPDATE）：锁内重算已退数，杜绝两个并发退库同时
        // 通过额度校验导致的超额退库（TOCTOU）——后到者在先到者提交前会阻塞等待。
        Outbound sales = outboundMapper.selectByIdForUpdate(id);
        if (sales == null) {
            throw new BusinessException("销售记录不存在");
        }
        BigDecimal salesNumber = sales.getNumber() != null ? sales.getNumber() : BigDecimal.ZERO;
        // 已退库数量（不从原始单改写数字，改用退库单反算剩余可退）
        BigDecimal returned = outboundReturnMapper.sumReturnedBySalesId(id);
        BigDecimal available = salesNumber.subtract(returned);
        if (number.compareTo(available) > 0) {
            throw new BusinessException("退库数量不能超过可退数量（剩余可退："
                    + available.stripTrailingZeros().toPlainString() + "）");
        }
        Integer goodsId = sales.getGoodsid();
        if (goodsId == null) {
            throw new BusinessException("该销售记录未关联商品");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("退货商品不存在");
        }
        // 部门退库回仓：商品库存增加。
        // 回仓仓位 = 原出库单的发货仓位 —— 从 A 部门发的货必须退回 A 部门，
        // 否则部门结存会被"出库扣 A、退货加中心仓"悄悄转移而无人察觉。
        // 原单为"自动分配"（deptid 为空）时退回中心仓，与升级前行为完全一致。
        Integer backDeptId = sales.getDeptid();
        goodsService.adjustStock(goodsId, number, StockChangeTypeEnum.OUTBOUND_RETURN, "退库单", backDeptId);
        // 不再改写 sales.number（保留原始销售数量，保证出库汇总统计准确）

        // 添加退货单信息
        OutboundReturn salesback = new OutboundReturn();
        salesback.setGoodsid(goodsId);
        salesback.setNumber(number);
        User user = WebUtils.currentUserOrNull();
        salesback.setOperateperson(user != null ? user.getName() : "未知用户");
        salesback.setSalebackprice(sales.getSaleprice());
        salesback.setPaytype(sales.getPaytype());
        salesback.setOutboundReturnTime(new Date());
        salesback.setRemark(remark);
        salesback.setCustomerid(sales.getCustomerid());
        salesback.setSalesid(sales.getId());
        // 记录回仓仓位：供「取消退库」按同一仓位扣回（否则取消时无从判断该动哪个仓位）
        salesback.setDeptid(backDeptId);
        getBaseMapper().insert(salesback);
    }

    /**
     * 取消部门退库：回滚库存与销售单剩余数量。
     * @param id 退库单ID
     */
    @Override
    public void cancelOutboundReturn(Integer id) {
        if (id == null) {
            throw new BusinessException("退库记录ID不能为空");
        }
        OutboundReturn salesback = getBaseMapper().selectById(id);
        if (salesback == null) {
            throw new BusinessException("退货记录不存在");
        }
        Integer goodsId = salesback.getGoodsid();
        BigDecimal number = salesback.getNumber() != null ? salesback.getNumber() : BigDecimal.ZERO;
        // 先原子删除作为「并发取消守卫」：受影响行数=0 说明该单已被并发取消/删除，
        // 此时不再回扣库存，避免两个并发取消把库存重复扣减。
        int deleted = getBaseMapper().deleteById(id);
        if (deleted == 0) {
            throw new BusinessException("该退货记录已被取消，请勿重复操作");
        }
        if (goodsId != null && number.signum() > 0) {
            // 取消退库：商品库存扣回（delta<0 走并发安全的 decreaseStock，仅在删除抢占成功后执行）。
            // 按退货单自己记录的仓位扣回，与当初回加的仓位严格对称。
            goodsService.adjustStock(goodsId, number.negate(), StockChangeTypeEnum.OUTBOUND_RETURN, "退库取消",
                    salesback.getDeptid());
        }
        // 取消退库不再回写 sales.number（原始销售数量保持不变）
    }
}
