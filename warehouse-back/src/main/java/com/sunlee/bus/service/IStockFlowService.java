package com.sunlee.bus.service;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.StockFlow;
import com.sunlee.bus.enums.StockChangeTypeEnum;

import java.util.Collection;
import java.util.Date;
import java.util.Map;

/**
 * 库存变动流水账服务。
 *
 * <p>对上层暴露两个能力：<b>记账</b>（{@link #record}）与<b>查账</b>
 * （{@link #sumPeriodChange}）。记账由 {@code GoodsServiceImpl#adjustStock} 统一调用，
 * 业务模块不直接使用。
 *
 * @see StockFlow
 * @author sunlee
 */
public interface IStockFlowService extends IService<StockFlow> {

    /**
     * 记一笔库存变动流水。
     *
     * <p><b>调用约定</b>：必须在库存 UPDATE 成功之后、同一事务内调用。
     * {@code afterNumber} 传入变动后的余额，使账本能自证（{@code after − change} 即变动前余额）。
     *
     * @param goodsId      商品ID
     * @param type         变动类型（决定是否参与盘点期间净变动聚合）
     * @param changeNumber 带符号变动量
     * @param afterNumber  变动后余额；传 null 时按"无法确定"记为 0 并记录告警，不阻断主流程
     * @param sourceNo     来源单号，可为 null
     * @param operator     操作人，传 null 时按当前登录用户解析
     * @param remark       备注，可为 null
     */
    void record(Integer goodsId, StockChangeTypeEnum type, BigDecimal changeNumber,
                BigDecimal afterNumber, String sourceNo, String operator, String remark);

    /**
     * 批量聚合时间窗内各商品的净变动量（左开右闭）。
     *
     * <p><b>同秒歧义说明</b>：operatetime 为秒级 DATETIME，同一秒内无法区分先后。
     * 本方法仅供<b>无流水水位的历史盘点单</b>回退使用；新单据应走
     * {@link #sumPeriodChangeByIdRange}（流水 ID 水位，精确无歧义）。
     *
     * @param goodsIds      商品ID集合，空集合返回空 Map
     * @param fromExclusive 窗口左端（不含）
     * @param toInclusive   窗口右端（含）
     * @return 商品ID → 净变动；<b>无变动的商品不会出现在 Map 中</b>，
     *         调用方取值需用 {@code getOrDefault(id, BigDecimal.ZERO)}
     */
    Map<Integer, BigDecimal> sumPeriodChange(Collection<Integer> goodsIds,
                                             Date fromExclusive, Date toInclusive);

    /**
     * 批量聚合「流水 ID 区间」内各商品的净变动量（v1.7.3 水位机制）。
     *
     * <p>流水主键自增、与提交先后一致，以 ID 为窗口边界可精确区分
     * "建单快照前 / 实盘冻结前"的变动，彻底消除秒级时间戳的同秒歧义。
     *
     * @param goodsIds        商品ID集合，空集合返回空 Map
     * @param fromIdExclusive 左界（建单快照水位，不含）
     * @param toIdInclusive   右界（提交水位，含）
     * @return 商品ID → 净变动；无变动的商品不出现在 Map 中
     */
    Map<Integer, BigDecimal> sumPeriodChangeByIdRange(Collection<Integer> goodsIds,
                                                      long fromIdExclusive, long toIdInclusive);

    /**
     * 当前流水表最大 ID（水位）。建单快照前、提交时各打一次，
     * 与 {@link #sumPeriodChangeByIdRange} 配套构成精确的期间变动窗口。
     *
     * @return MAX(bus_stock_flow.id)，空表返回 0
     */
    long currentMaxFlowId();
}
