package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import java.math.BigDecimal;

import com.sunlee.sys.common.CollectUtils;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.sys.common.PaginationUtil;


import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutboundReturnService;
import com.sunlee.bus.vo.OutboundReturnVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-05-01
 */
@RestController
@RequestMapping("/outboundReturn")
@Slf4j
public class OutboundReturnController {

    @Autowired
    private IOutboundReturnService outboundReturnService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private IOperationLogService operationLogService;

    @Autowired
    private NameFillSupport nameFillSupport;

    /**
     * 添加退库信息（部门退库回仓）
     * @param id    销售单ID
     * @param number    退库数量
     * @param remark    备注
     * @return
     */
    @RequestMapping("addOutboundReturn")
    public ResultObj addOutboundReturn(String id,BigDecimal number,String remark){
        try {
            outboundReturnService.addOutboundReturn(id,number,remark);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("添加", "部门退库", "部门退库回仓, 销售单ID=" + id + ", 数量=" + number, user != null ? user.getName() : "未知用户");
            return ResultObj.BACKINPORT_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("操作退库记录失败", e);
            return ResultObj.BACKINPORT_ERROR;
        }
    }

    /**
     * 查询商品退库记录
     * @param returnVo
     * @return
     */
    @RequestMapping("loadAllOutboundReturn")
    public DataGridView loadAllOutboundReturn(OutboundReturnVo returnVo){
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        IPage<OutboundReturn> page = outboundReturnService.pageByCondition(
                PaginationUtil.safePage(returnVo.getPage()),
                PaginationUtil.safeLimit(returnVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                returnVo);
        List<OutboundReturn> records = page.getRecords();
        if (!records.isEmpty()) {
            Map<Integer, String> customerMap = nameFillSupport.customerNameMap(NameFillSupport.collectIds(records, OutboundReturn::getCustomerid));
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(records, OutboundReturn::getGoodsid));
            NameFillSupport.apply(records, customerMap, OutboundReturn::getCustomerid, OutboundReturn::setCustomername);
            NameFillSupport.applyGoodsDetail(records, goodsMap, OutboundReturn::getGoodsid, OutboundReturn::setGoodsname, OutboundReturn::setSize);
        }
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 取消部门退库（删除记录并回滚库存）
     * @param id
     * @return
     */
    @RequestMapping("cancelOutboundReturn")
    public ResultObj cancelOutboundReturn(Integer id){
        outboundReturnService.cancelOutboundReturn(id);
        User user = WebUtils.currentUserOrNull();
        operationLogService.record("删除", "部门退库", "取消部门退库 ID=" + id, user != null ? user.getName() : "未知用户");
        return ResultObj.CANCEL_SUCCESS;
    }

}

