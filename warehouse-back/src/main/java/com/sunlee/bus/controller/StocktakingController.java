package com.sunlee.bus.controller;


import lombok.extern.slf4j.Slf4j;
import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.service.IStocktakingService;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 库存盘点（账实核对流程）
 * 新建（快照账面数量）→ 录入实盘 → 提交 → 库管员审核：按盈亏差额原子调整库存。
 *
 * <p><b>职责</b>：只做 HTTP 入参绑定与统一异常兜底；业务校验、状态流转、盈亏调账、
 * 操作日志一律在 {@link IStocktakingService} 内完成（操作人姓名经 {@link CurrentOperatorSupport}
 * 在无登录态时兜底，避免各方法重复样板代码）。
 */
@RestController
@RequestMapping("/stocktaking")
@Slf4j
public class StocktakingController {

    @Autowired
    private IStocktakingService stocktakingService;

    @Autowired
    private CurrentOperatorSupport currentOperatorSupport;

    /**
     * 分页查询盘点单
     */
    @RequestMapping("loadAllStocktaking")
    public DataGridView loadAllStocktaking(Integer page, Integer limit, Integer status) {
        IPage<Stocktaking> p = stocktakingService.loadAllStocktaking(page, limit, status);
        return new DataGridView(p.getTotal(), p.getRecords());
    }

    /**
     * 查询盘点单明细
     */
    @RequestMapping("loadStocktakingItems")
    public DataGridView loadStocktakingItems(Integer stocktakingid) {
        List<StocktakingItem> items = stocktakingService.loadStocktakingItems(stocktakingid);
        return new DataGridView((long) items.size(), items);
    }

    /**
     * 新建盘点单：快照当前全部在库商品的账面数量
     */
    @PostMapping("addStocktaking")
    public ResultObj addStocktaking(@RequestBody Stocktaking stocktaking) {
        stocktakingService.saveStocktaking(stocktaking);
        return ResultObj.ADD_SUCCESS;
    }

    /**
     * 录入/修改实盘数量（仅草稿状态允许）
     */
    @PostMapping("updateRealNumber")
    public ResultObj updateRealNumber(Integer id, Integer itemId, BigDecimal realNumber) {
        stocktakingService.updateRealNumber(id, itemId, realNumber,
                currentOperatorSupport.currentName("盘点人"));
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 未盘明细按账面数量填充（v1.7.1：「实盘数量默认为账面数量」）。
     * 仅填充未录入（realnumber IS NULL）的明细，已手工录入的行保持不动；仅草稿状态允许。
     */
    @PostMapping("updateRealNumberByBook")
    public ResultObj updateRealNumberByBook(Integer id) {
        int filled = stocktakingService.fillRealByBook(id);
        return new ResultObj(200, "已按账面数量填充实盘数 " + filled + " 条明细");
    }

    /**
     * 提交盘点单：草稿 → 待审核（原子抢占）
     */
    @RequestMapping("submitStocktaking")
    public ResultObj submitStocktaking(Integer id) {
        stocktakingService.submitStocktaking(id, currentOperatorSupport.currentName("盘点人"));
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 库管员审核：待审核 → 已审核（原子抢占），按盈亏差额原子调整库存
     */
    @PostMapping("auditStocktaking")
    public ResultObj auditStocktaking(Integer id) {
        stocktakingService.auditStocktaking(id, currentOperatorSupport.currentName("库管员"));
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 作废盘点单：草稿/待审核 → 已作废（原子抢占），不动库存
     */
    @RequestMapping("voidStocktaking")
    public ResultObj voidStocktaking(Integer id) {
        stocktakingService.voidStocktaking(id, currentOperatorSupport.currentName("库管员"));
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 删除盘点单（仅草稿状态可删）
     */
    @PostMapping("deleteStocktaking")
    public ResultObj deleteStocktaking(Integer id) {
        stocktakingService.deleteStocktaking(id);
        return ResultObj.DELETE_SUCCESS;
    }
}
