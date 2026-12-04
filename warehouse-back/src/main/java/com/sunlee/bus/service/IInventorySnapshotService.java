package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.InventorySnapshot;
import com.sunlee.bus.vo.InventorySnapshotVo;

import java.util.List;
import java.util.Map;

public interface IInventorySnapshotService extends IService<InventorySnapshot> {

    /**
     * A-01 第二批：管理页快照分页查询条件下沉。
     *
     * <p>只服务 {@code loadAll}；导出端点因有独立范围闸门与行数上限，继续在 Controller 内构造条件。
     */
    IPage<InventorySnapshot> pageByCondition(long pageNo, long limit, InventorySnapshotVo vo);

    List<String> loadAllSnapshotDates();

    /**
     * 按快照日期聚合的月度摘要（v1.8.21「月末库存快照」管理页列表数据）。
     *
     * <p>每行对应一个快照日期：所属月份、SKU 数、库存总金额、生成时间。
     * 注意金额只汇总本日期的行——同月存在多期快照时（手工补生成所致），
     * 各期是独立留档，跨日期求和会把同一批商品算两遍。
     *
     * @param month 月份筛选（yyyy-MM，可空 = 全部）
     */
    List<Map<String, Object>> loadMonthSummaries(String month);

    /**
     * 按快照日期删除整期快照（v1.8.21 管理页「删除」动作）。
     *
     * <p>快照是历史月末留档，删除后无法由当前库存重算，属高危操作：
     * 调用方（Controller）负责权限拦截（inventorySnapshot:delete），
     * 前端负责二次确认并回显行数与总金额。
     *
     * @param snapshotDate 快照日期（yyyy-MM-dd）
     * @return 实际删除的行数
     */
    long deleteSnapshotByDate(String snapshotDate);

    void generateMonthlySnapshot(String snapshotDate);

    /**
     * 月末快照缺失时的补生成（幂等）：该日期已有快照则跳过返回 false，
     * 否则按 {@link #generateMonthlySnapshot} 的同一事务/命名锁路径生成并返回 true。
     *
     * <p>与手动「生成快照」的区别：手动生成是<b>先删后重建</b>（可重复点击刷新），
     * 补生成是<b>只补缺</b>——绝不动已有快照行，避免月初补跑覆盖月末准点快照。
     *
     * @param snapshotDate 月末日期（yyyy-MM-dd）
     * @return true=本次补生成了；false=该日期已有快照，跳过
     */
    boolean generateMonthEndSnapshotIfAbsent(String snapshotDate);
}
