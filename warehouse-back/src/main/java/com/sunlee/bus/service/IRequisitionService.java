package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Requisition;
import com.sunlee.bus.vo.RequisitionVo;
import com.sunlee.sys.common.DataGridView;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Map;

public interface IRequisitionService extends IService<Requisition> {

    /**
     * 保存出库申请单（主表 + 明细，同一事务）
     */
    void saveRequisition(Requisition requisition);

    /**
     * 库管员确认出库：逐条生成出库记录并扣减库存
     */
    void confirmRequisition(Integer id, String operateperson);

    /**
     * 库管员驳回申请
     */
    void rejectRequisition(Integer id, String operateperson, String reason);

    /**
     * 分页查询（按部门/状态/时间过滤，并按权限隔离数据范围）
     */
    DataGridView loadAllRequisition(RequisitionVo vo);

    /**
     * 查询申请单明细
     */
    List<com.sunlee.bus.entity.RequisitionItem> loadItems(Integer requisitionid);

    /**
     * 批量查询多个申请单的明细（v1.8.52 / Q-01）。
     *
     * <p>原实现由 Controller 在循环里逐单调用 {@link #loadItems(Integer)}，
     * 每单固定 2 次查询（明细 + 商品回填），N 单产生 2N+ 次往返——
     * 接口名写作 batch、语义上却是「把 N+1 从浏览器搬到服务端」。
     *
     * <p>本方法把查询次数收敛为<b>恒定 2 次</b>：一次
     * {@code requisitionid IN (...)} 取全部明细，一次 {@code listByIds} 回填商品。
     *
     * @param requisitionids 申请单 ID 集合；空集合直接返回空 Map
     * @return 申请单 ID → 明细列表。请求的每个 ID 都会出现在结果中
     *         （无明细的单据映射为空列表，不是缺键），便于前端按 ID 取用
     */
    Map<Integer, List<com.sunlee.bus.entity.RequisitionItem>> loadItemsBatch(
            java.util.Collection<Integer> requisitionids);

    /**
     * 删除申请单（仅未出库状态可删，软删主表与明细）
     */
    void deleteRequisition(Integer id);
}
