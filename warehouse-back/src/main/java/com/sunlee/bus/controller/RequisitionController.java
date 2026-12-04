package com.sunlee.bus.controller;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.entity.Requisition;
import com.sunlee.bus.entity.RequisitionItem;
import com.sunlee.bus.service.IRequisitionService;
import com.sunlee.bus.vo.RequisitionVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/requisition")
@Slf4j
public class RequisitionController {

    @Autowired
    private IRequisitionService requisitionService;

    /**
     * v1.8.53 候选 / D-03：批量明细单次最多 500 个申请单（与分页插件 maxLimit 一致）。
     * todo 页每页最多 500 行，故正常请求永不触发上限。
     */
    static final int MAX_BATCH_IDS = PaginationUtil.MAX_LIMIT;

    /** ids 原始文本长度上限（500 个 int ID 加逗号约 5KB，留一倍余量），先挡住超大 split。 */
    static final int MAX_BATCH_IDS_TEXT = 10000;

    /**
     * v1.8.53 候选 / D-03：解析并收紧批量 ID。
     *
     * <p>原实现只做格式过滤，超长 ID 串会生成超大 IN 子句并放大结果集；
     * 这里同时做「文本长度闸门 + 去重 + 数量上限」。去重后仍按首次出现顺序返回，
     * 与 Service 的「返回 Map 键顺序 = 入参顺序」契约一致。
     *
     * <p>包级可见的静态方法，便于不启 Spring 容器直接做行为单测。
     */
    static java.util.Collection<Integer> parseBatchIds(String ids) {
        java.util.LinkedHashSet<Integer> result = new java.util.LinkedHashSet<>();
        if (ids == null || ids.isEmpty()) {
            return result;
        }
        if (ids.length() > MAX_BATCH_IDS_TEXT) {
            throw new BusinessException("批量明细查询参数过长（上限 " + MAX_BATCH_IDS_TEXT + " 字符）");
        }
        for (String s : ids.split(",")) {
            String t = s.trim();
            if (t.isEmpty()) {
                continue;
            }
            try {
                result.add(Integer.valueOf(t));
            } catch (NumberFormatException e) {
                log.debug("跳过无法解析的申请单ID: {}", s);
            }
            if (result.size() > MAX_BATCH_IDS) {
                throw new BusinessException("批量明细查询最多支持 " + MAX_BATCH_IDS + " 个申请单，请缩小查询范围");
            }
        }
        return result;
    }

    /**
     * 分页查询出库申请单
     */
    @RequestMapping("loadAllRequisition")
    public DataGridView loadAllRequisition(RequisitionVo vo) {
        return requisitionService.loadAllRequisition(vo);
    }

    /**
     * 查询申请单明细
     */
    @RequestMapping("loadRequisitionItems")
    public DataGridView loadRequisitionItems(Integer requisitionid) {
        List<RequisitionItem> items = requisitionService.loadItems(requisitionid);
        return new DataGridView((long) items.size(), items);
    }

    /**
     * 批量查询多个申请单的明细（返回 Map<申请单ID, List<明细>>，消除前端 N+1 请求）
     * @param ids 逗号分隔的申请单 ID，如 "1,2,3"
     *
     * <p>v1.8.52 / Q-01：原实现在循环里逐单调 {@code loadItems}，每单 2 次查询，
     * 接口名叫 batch 却把 N+1 从浏览器搬到了服务端。现改为先解析出全部合法 ID，
     * 再一次委派 {@code loadItemsBatch}（内部固定 2 次查询）。
     */
    @RequestMapping("loadItemsBatch")
    public Map<String, Object> loadItemsBatch(String ids) {
        Map<String, Object> result = new java.util.HashMap<>();
        if (ids == null || ids.isEmpty()) {
            result.put("data", java.util.Collections.emptyMap());
            return result;
        }
        // 解析阶段：D-03 起经 parseBatchIds 统一做文本长度闸门、去重与数量上限，不触库
        java.util.Collection<Integer> validIds = parseBatchIds(ids);
        // 查询阶段：恒定 2 次（一次 IN 明细 + 一次 listByIds 回填商品）
        result.put("data", requisitionService.loadItemsBatch(validIds));
        return result;
    }

    /**
     * 提交出库申请单（含明细）
     */
    @RequestMapping("addRequisition")
    public ResultObj addRequisition(@RequestBody Requisition requisition) {
        try {
            requisitionService.saveRequisition(requisition);
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("提交出库申请单失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 库管员确认出库。
     *
     * <p>v1.8.53 候选 / T-04：原先本方法上的 @OpLog 与 Service 内 writeLog("确认出库", ...)
     * 双写（一次确认落 2 条日志，且切面在主事务外同步 INSERT）。日志统一由
     * {@code RequisitionServiceImpl#writeLog} 经 OperationLogSupport 在事务结束后写，
     * 描述含单据 ID 与部门，信息量更大；此处不再重复埋点，请勿恢复 @OpLog。
     */
    @RequestMapping("confirmRequisition")
    public ResultObj confirmRequisition(Integer id) {
        try {
            User user = WebUtils.currentUserOrNull();
            String operator = user != null ? user.getName() : "库管员";
            requisitionService.confirmRequisition(id, operator);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("确认出库失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 库管员驳回申请
     */
    @RequestMapping("rejectRequisition")
    public ResultObj rejectRequisition(Integer id, String reason) {
        try {
            User user = WebUtils.currentUserOrNull();
            String operator = user != null ? user.getName() : "库管员";
            requisitionService.rejectRequisition(id, operator, reason);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("驳回申请失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 删除申请单（仅未出库/已驳回状态）
     */
    @RequestMapping("deleteRequisition")
    public ResultObj deleteRequisition(Integer id) {
        try {
            requisitionService.deleteRequisition(id);
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("删除申请单失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }
}
