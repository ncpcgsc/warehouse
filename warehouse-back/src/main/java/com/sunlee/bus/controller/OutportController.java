package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import java.math.BigDecimal;

import com.sunlee.sys.common.CollectUtils;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.sys.common.PaginationUtil;


import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutportService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.vo.OutportVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-04-10
 */
@RestController
@RequestMapping("/outport")
@Slf4j
public class OutportController {

    @Autowired
    private IOutportService outportService;

    @Autowired
    private IProviderService providerService;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private IOperationLogService operationLogService;

    @Autowired
    private NameFillSupport nameFillSupport;

    /**
     * 添加退货信息
     * @param id    进货单ID
     * @param number    退货数量
     * @param remark    备注
     * @return
     */
    @RequestMapping("addOutport")
    public ResultObj addOutport(String id,BigDecimal number,String remark){
        try {
            outportService.addOutport(id,number,remark);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("添加", "退回供应商", "进货退货, 进货单ID=" + id + ", 数量=" + number, user != null ? user.getName() : "未知用户");
            return ResultObj.BACKINPORT_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("操作退货记录失败", e);
            return ResultObj.BACKINPORT_ERROR;
        }
    }

    /**
     * 取消退货（删除记录并回滚库存）
     * @param id
     * @return
     */
    @RequestMapping("cancelOutport")
    public ResultObj cancelOutport(Integer id){
        try {
            outportService.cancelOutport(id);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("删除", "退回供应商", "取消退货 ID=" + id, user != null ? user.getName() : "未知用户");
            return ResultObj.CANCEL_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("取消退货失败", e);
            return ResultObj.CANCEL_ERROR;
        }
    }

    /**t
     * 查询商品退货
     * @param outportVo
     * @return
     */
    @RequestMapping("loadAllOutport")
    public DataGridView loadAllOuport(OutportVo outportVo){
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        IPage<Outport> page1 = outportService.pageByCondition(
                PaginationUtil.safePage(outportVo.getPage()),
                PaginationUtil.safeLimit(outportVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                outportVo);
        List<Outport> records = page1.getRecords();
        if (!records.isEmpty()) {
            Map<Integer, String> providerMap = nameFillSupport.providerNameMap(NameFillSupport.collectIds(records, Outport::getProviderid));
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(records, Outport::getGoodsid));
            NameFillSupport.apply(records, providerMap, Outport::getProviderid, Outport::setProvidername);
            NameFillSupport.applyGoodsDetail(records, goodsMap, Outport::getGoodsid, Outport::setGoodsname, Outport::setSize);
        }
        return new DataGridView(page1.getTotal(),page1.getRecords());
    }

}

