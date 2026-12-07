package com.sunlee.bus.controller;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.service.ITransferService;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 库存调拨（部门间备件<strong>真实移库</strong>，基于 {@code bus_stock} 部门结存）
 *
 * <p>执行时按调出部门结存实时余额做零和移库（余额不足整单回滚），不改变公司总量
 * {@code bus_goods.number}；建单时快照调出部门余额到 {@code TransferItem.bookstock}，
 * 执行时据此识别「建单→执行期间」的库存变动并写操作日志冲销记录（对称盘点 {@code booknumber}）。
 *
 * <p><b>职责</b>：只做 HTTP 入参绑定与统一异常兜底；业务校验、状态流转、操作日志
 * 一律在 {@link ITransferService} 内完成（操作人姓名经 {@link CurrentOperatorSupport}
 * 在无登录态时兜底，避免各方法重复样板代码）。
 */
@RestController
@RequestMapping("/transfer")
@Slf4j
public class TransferController {

    @Autowired
    private ITransferService transferService;

    @Autowired
    private CurrentOperatorSupport currentOperatorSupport;

    /**
     * 分页查询调拨单。
     *
     * <p><b>数据权限</b>：普通部门用户<b>强制</b>只看本部门相关的调出/调入单
     * （请求参数 {@code customerid} 一律忽略）；仅超管或持有 {@code transfer:execute}
     * 的角色可用 {@code customerid} 指定部门过滤，不传=看全部。
     */
    @RequestMapping("loadAllTransfer")
    public DataGridView loadAllTransfer(Integer page, Integer limit, Integer customerid, Integer status) {
        IPage<Transfer> p = transferService.loadAllTransfer(page, limit, customerid, status);
        return new DataGridView(p.getTotal(), p.getRecords());
    }

    /**
     * 查询调拨单明细（含商品名称/编码/规格填充）
     *
     * <p><b>数据权限（v1.8.68 / P0-2）</b>：与 {@code loadAllTransfer} 同口径 —— 非特权用户
     * 只能读取「调出或调入部门 = 本部门」的调拨单明细；越权与单据不存在一律返回<b>空集</b>
     * （不抛 403，避免用「有无数据」反推单据存在性）。范围判定在 service 内完成，
     * 不得在 Controller 用请求参数绕过。
     */
    @RequestMapping("loadTransferItems")
    public DataGridView loadTransferItems(Integer transferid) {
        List<TransferItem> items = transferService.loadTransferItems(transferid);
        return new DataGridView((long) items.size(), items);
    }

    /**
     * 发起调拨（含明细校验与落库）
     */
    @RequestMapping("addTransfer")
    public ResultObj addTransfer(@RequestBody Transfer transfer) {
        try {
            transferService.saveTransfer(transfer);
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("发起调拨失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 库管员审核执行（原子抢占，校验商品存在）
     */
    @RequestMapping("executeTransfer")
    public ResultObj executeTransfer(Integer id) {
        try {
            // 操作人经公共组件解析：无登录态（如并发重试的旁路请求）兜底为"库管员"
            transferService.executeTransfer(id, currentOperatorSupport.currentName("库管员"));
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("审核执行调拨单失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 库管员驳回（原子抢占）
     */
    @RequestMapping("rejectTransfer")
    public ResultObj rejectTransfer(Integer id, String reason) {
        try {
            transferService.rejectTransfer(id, currentOperatorSupport.currentName("库管员"), reason);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("驳回调拨单失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 删除调拨单（仅待审核状态可删）
     */
    @RequestMapping("deleteTransfer")
    public ResultObj deleteTransfer(Integer id) {
        try {
            transferService.deleteTransfer(id);
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("删除调拨单失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }
}
