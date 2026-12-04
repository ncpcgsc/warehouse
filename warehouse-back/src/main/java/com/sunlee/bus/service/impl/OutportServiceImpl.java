package com.sunlee.bus.service.impl;

import java.math.BigDecimal;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.mapper.OutportMapper;
import com.sunlee.bus.service.IOutportService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.vo.OutportVo;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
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
 * @since 2026-04-10
 */
@Service
@Transactional
public class OutportServiceImpl extends ServiceImpl<OutportMapper, Outport> implements IOutportService {

    @Autowired
    private InportMapper inportMapper;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private OutportMapper outportMapper;

    /** A-01 第二批：退货列表查询条件下沉（page/limit 夹紧仍留 Controller）。 */
    @Override
    public IPage<Outport> pageByCondition(long pageNo, long limit, OutportVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：providerid/goodsid 等值 + outputtime 闭区间 + 倒序。 */
    static QueryWrapper<Outport> buildCondition(OutportVo vo) {
        QueryWrapper<Outport> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getProviderid() != null && vo.getProviderid() != 0, "providerid", vo.getProviderid());
            qw.eq(vo.getGoodsid() != null && vo.getGoodsid() != 0, "goodsid", vo.getGoodsid());
            qw.ge(vo.getStartTime() != null, "outputtime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "outputtime", vo.getEndTime());
        }
        qw.orderByDesc("outputtime");
        return qw;
    }

    /**
     * 添加进货退货（退回供应商）：校验退货额度，原子扣减商品库存与进货单剩余数量。
     * @param id        进货单ID
     * @param number    退货数量
     * @param remark    备注
     */
    @Override
    public void addOutport(String id, BigDecimal number, String remark) {
        if (id == null || number == null || number.signum() <= 0) {
            throw new BusinessException("退货单或数量不合法");
        }
        // 行级排他锁（SELECT ... FOR UPDATE）：锁内重算已退数，杜绝两个并发退货同时
        // 通过额度校验导致的超额退货（TOCTOU）——后到者在先到者提交前会阻塞等待。
        Inport inport = inportMapper.selectByIdForUpdate(id);
        if (inport == null) {
            throw new BusinessException("进货记录不存在");
        }
        BigDecimal inportNumber = inport.getNumber() != null ? inport.getNumber() : BigDecimal.ZERO;
        // 已退货数量（不从原始单改写数字，改用退货单反算剩余可退）
        BigDecimal returned = outportMapper.sumReturnedByInportId(id);
        BigDecimal available = inportNumber.subtract(returned);
        if (number.compareTo(available) > 0) {
            throw new BusinessException("退货数量不能超过可退数量（剩余可退："
                    + available.stripTrailingZeros().toPlainString() + "）");
        }
        Integer goodsId = inport.getGoodsid();
        if (goodsId == null) {
            throw new BusinessException("该进货记录未关联商品");
        }
        if (goodsService.getById(goodsId) == null) {
            throw new BusinessException("退货商品不存在");
        }
        // 商品库存减少（退回供应商），原子校验，避免负库存
        goodsService.adjustStock(goodsId, number.negate(), StockChangeTypeEnum.OUTPORT, "退货单");
        // 不再改写 inport.number（保留原始进货数量，保证采购汇总统计准确）

        // 添加退货单信息
        Outport outport = new Outport();
        outport.setGoodsid(goodsId);
        outport.setNumber(number);
        User user = WebUtils.currentUserOrNull();
        outport.setOperateperson(user != null ? user.getName() : "未知用户");
        outport.setOutportprice(inport.getInportprice());
        outport.setPaytype(inport.getPaytype());
        outport.setOutputtime(new Date());
        outport.setRemark(remark);
        outport.setProviderid(inport.getProviderid());
        outport.setInportid(inport.getId());
        getBaseMapper().insert(outport);
    }

    /**
     * 取消进货退货：回滚库存与进货单剩余数量。
     * @param id 退货单ID
     */
    @Override
    public void cancelOutport(Integer id) {
        if (id == null) {
            throw new BusinessException("退货记录ID不能为空");
        }
        Outport outport = getBaseMapper().selectById(id);
        if (outport == null) {
            throw new BusinessException("退货记录不存在");
        }
        Integer goodsId = outport.getGoodsid();
        BigDecimal number = outport.getNumber() != null ? outport.getNumber() : BigDecimal.ZERO;
        // 先原子删除作为「并发取消守卫」：受影响行数=0 说明该单已被并发取消/删除，
        // 此时不再回滚库存，避免两个并发取消把库存重复加回（虚增）。
        int deleted = getBaseMapper().deleteById(id);
        if (deleted == 0) {
            throw new BusinessException("该退货记录已被取消，请勿重复操作");
        }
        if (goodsId != null && number.signum() > 0) {
            // 取消退货：商品库存加回（并发安全，仅在删除抢占成功后执行）
            goodsService.adjustStock(goodsId, number, StockChangeTypeEnum.OUTPORT, "退货单取消");
        }
        // 取消退货不再回写 inport.number（原始进货数量保持不变）
    }
}
