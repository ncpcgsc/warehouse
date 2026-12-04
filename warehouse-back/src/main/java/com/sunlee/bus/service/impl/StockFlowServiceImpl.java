package com.sunlee.bus.service.impl;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.StockFlow;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.StockFlowMapper;
import com.sunlee.bus.service.IStockFlowService;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存变动流水账服务实现。
 *
 * <p><b>事务约定</b>：类级 {@code @Transactional} 使用<b>默认传播 REQUIRED</b> ——
 * 记账必须与库存 UPDATE 同生共死：库存扣了而账没记，账本就会出现缺口，
 * 盘点期间变动随之算错；反过来账记了而库存没动，更是凭空造出流水。
 * 两者同事务是最低要求，因此绝不能用 REQUIRES_NEW 把记账拆出去
 * （对比：{@code OperationLogService#recordInNewTransaction} 的日志语义要求
 * 业务回滚后日志仍保留，与本表相反）。
 *
 * <p><b>失败策略</b>：记账异常一律向上抛出，使整个库存操作回滚。
 * 不做"记账失败就吞掉"的处理 —— 那会让账本静默失真，比操作失败更危险。
 *
 * @author sunlee
 */
@Service
@Transactional
@Slf4j
public class StockFlowServiceImpl extends ServiceImpl<StockFlowMapper, StockFlow>
        implements IStockFlowService {

    @Override
    public void record(Integer goodsId, StockChangeTypeEnum type, BigDecimal changeNumber,
                       BigDecimal afterNumber, String sourceNo, String operator, String remark) {
        if (goodsId == null || changeNumber == null || changeNumber.compareTo(BigDecimal.ZERO) == 0) {
            // 零变动不记账：既无信息量，又会污染“某商品在窗口内是否有变动”的判定
            return;
        }
        StockFlow flow = new StockFlow();
        flow.setGoodsId(goodsId);
        flow.setChangeType((type != null ? type : StockChangeTypeEnum.OTHER).getCode());
        flow.setChangeNumber(changeNumber);
        flow.setAfterNumber(afterNumber != null ? afterNumber : BigDecimal.ZERO);
        flow.setSourceNo(sourceNo);
        flow.setOperateperson(operator != null ? operator : currentUserName());
        flow.setOperatetime(new Date());
        flow.setRemark(remark);
        if (afterNumber == null) {
            // 不阻断主流程，但要留痕：after 缺失意味着账本自证能力下降
            log.warn("[库存流水] 变动后余额未知，已按 0 记账（商品={}, 变动={}, 类型={}）",
                    goodsId, changeNumber, flow.getChangeType());
        }
        this.save(flow);
    }

    @Override
    public Map<Integer, BigDecimal> sumPeriodChange(Collection<Integer> goodsIds,
                                                 Date fromExclusive, Date toInclusive) {
        if (goodsIds == null || goodsIds.isEmpty()) {
            return Collections.emptyMap();
        }
        if (fromExclusive == null || toInclusive == null || !toInclusive.after(fromExclusive)) {
            // 窗口无效（未提交 / 提交时刻不晚于建单时刻，如历史单据的退化区间）视为"没有期间变动"
            return Collections.emptyMap();
        }
        List<Map<String, Object>> rows = baseMapper.sumPeriodChange(
                goodsIds, fromExclusive, toInclusive,
                StockChangeTypeEnum.periodDeltaExcludedCodes());
        Map<Integer, BigDecimal> result = new HashMap<>(Math.max(4, rows.size() * 2));
        for (Map<String, Object> row : rows) {
            Integer gid = SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsId"));
            BigDecimal net = SqlRowReader.decimalOrNull(SqlRowReader.get(row, "netChange"));
            if (gid != null && net != null) {
                result.put(gid, net);
            }
        }
        return result;
    }

    /**
     * 流水 ID 区间聚合（v1.7.3 水位机制）：以流水主键为窗口边界，
     * 精确区分"建单快照前 / 实盘冻结前"的变动，消除秒级时间戳的同秒歧义。
     * 排除规则与时间窗版本一致（STOCKTAKE 自引用排除）。
     */
    @Override
    public Map<Integer, BigDecimal> sumPeriodChangeByIdRange(Collection<Integer> goodsIds,
                                                             long fromIdExclusive, long toIdInclusive) {
        if (goodsIds == null || goodsIds.isEmpty() || toIdInclusive <= fromIdExclusive) {
            // 空商品集合 / 区间无效（如提交时无新流水）→ 无期间变动
            return Collections.emptyMap();
        }
        List<Map<String, Object>> rows = baseMapper.sumPeriodChangeByIdRange(
                goodsIds, fromIdExclusive, toIdInclusive,
                StockChangeTypeEnum.periodDeltaExcludedCodes());
        Map<Integer, BigDecimal> result = new HashMap<>(Math.max(4, rows.size() * 2));
        for (Map<String, Object> row : rows) {
            Integer gid = SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsId"));
            BigDecimal net = SqlRowReader.decimalOrNull(SqlRowReader.get(row, "netChange"));
            if (gid != null && net != null) {
                result.put(gid, net);
            }
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public long currentMaxFlowId() {
        return baseMapper.selectMaxFlowId();
    }

    // ===================== 内部工具 =====================

    /**
     * 解析当前操作人姓名；非 HTTP 上下文（定时任务/启动期）返回"系统"而非抛异常。
     */
    private String currentUserName() {
        User user = WebUtils.currentUserOrNull();
        return user != null && user.getName() != null ? user.getName() : "系统";
    }

    // v1.8.35（复查 L2）：删除私有 columnValue，统一走 SqlRowReader.get（单一实现源）。

}
