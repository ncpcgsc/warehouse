package com.sunlee.bus.support;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.mapper.CustomerMapper;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.service.IStockFlowService;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 库存结存同步支撑（v1.8.52 / A-03 从 GoodsServiceImpl 拆出）。
 *
 * <p><b>职责</b>：把「{@code bus_goods.number} 变了之后，{@code bus_stock} 的部门分布怎么跟」
 * 这一子域独立出来——包括中心仓同步、级联扣减、指定仓位严格记账、仓位名解析。
 * 这些方法的共同特征是<b>都在 adjustStock 的同一个事务内执行</b>，
 * 失败必须整体回滚（绝不能出现「库存改了而账没记」的中间态）。
 *
 * <p><b>拆分理由（A-03）</b>：原 GoodsServiceImpl 575 行，同时承载
 * CRUD、删除守卫、导入支撑、库存写链路四条互不相干的职责。结存同步其中内聚度最高、
 * 与「单据 CRUD」耦合最低，拆出后：
 * <ul>
 *   <li>GoodsServiceImpl 回归「商品主数据 + 库存唯一写入口」两个职责；</li>
 *   <li>级联扣减这类多分支逻辑（中心仓足 / 不足 / 记账失败）有了独立归属，
 *       补单测时不必再启动整个 Service 上下文。</li>
 * </ul>
 *
 * <p><b>行为零变更</b>：方法体、SQL 调用顺序、异常文案、日志文案逐字保留。
 * 唯一改动是 afterStockChange 由 private 提为 public（供 GoodsServiceImpl 委托）。
 *
 * <p><b>不要单独调用本类的 public 方法</b>：afterStockChange 假设调用方已在本事务内
 * 完成 bus_goods 的 UPDATE。绕过 adjustStock 直接调它，会在「商品数量没变」的前提下
 * 改动部门结存，直接破坏恒等式 SUM(bus_stock) == SUM(bus_goods)。
 * 它是 adjustStock 的内部步骤，不是对外 API。
 */
@Slf4j
@Component
public class StockSettleSupport {

    /** 中心仓（总库）虚拟仓位 ID：bus_customer.id = 999999 */
    private static final int CENTER_STOCK_CUSTOMER_ID = 999999;

    /** 部门结存（bus_stock）：库存的部门分布视图，与 bus_goods.number 保持总量一致 */
    @Autowired
    private BusStockMapper busStockMapper;

    /** 库存变动流水账：让 bus_goods.number 的每一次变动都可追溯、可聚合 */
    @Autowired
    private IStockFlowService stockFlowService;

    /**
     * 仓位（bus_customer）查询：仅用于把「指定仓位结存不足」的报错写成可读名称。
     *
     * <p>用 Mapper 而不是 Service，是为了避免与 CustomerService 之间产生不必要的依赖环。
     */
    @Autowired
    private CustomerMapper customerMapper;

    /** 商品表：仅用于 getStockNumber 取变动后余额（账本自证） */
    @Autowired
    private GoodsMapper goodsMapper;

    public void afterStockChange(Integer goodsId, BigDecimal delta,
                                      StockChangeTypeEnum changeType, String sourceNo, Integer deptId) {
            // 变动后余额（账本自证用）。商品被并发删除或 number 为 NULL 时返回 null，
            // 由 StockFlowServiceImpl 按"未知"记账并告警，不阻断主流程
            BigDecimal after = goodsMapper.getStockNumber(goodsId);
            syncCenterStock(goodsId, delta, deptId);
            stockFlowService.record(goodsId, changeType, delta, after, sourceNo, null, null);
        }

    private void syncCenterStock(Integer goodsId, BigDecimal delta, Integer deptId) {
            // 指定了仓位 → 严格记在该仓位，不级联（见 syncDesignatedDept 的取舍说明）
            if (deptId != null) {
                syncDesignatedDept(goodsId, delta, deptId);
                return;
            }
            if (delta.signum() > 0) {
                busStockMapper.moveIn(goodsId, CENTER_STOCK_CUSTOMER_ID, delta);
                return;
            }
            BigDecimal remaining = delta.negate();

            // 第一阶段：先扣中心仓（可部分扣减）。若中心仓余额足以覆盖全部需求，
            // moveOut 一次成功即可返回；否则把中心仓能扣的部分先扣掉，剩余部分再走级联。
            BigDecimal centerBalance = busStockMapper.getBalance(goodsId, CENTER_STOCK_CUSTOMER_ID);
            if (centerBalance != null && centerBalance.signum() > 0) {
                BigDecimal take = remaining.min(centerBalance);
                if (busStockMapper.moveOut(goodsId, CENTER_STOCK_CUSTOMER_ID, take) > 0) {
                    remaining = remaining.subtract(take);
                }
            }
            if (remaining.signum() <= 0) {
                return;
            }

            // 第二阶段：中心仓不足部分，按持有量从大到小级联扣其它持有仓位。
            // 此时列表中仍可能包含中心仓剩余行，但余额 > 0 才参与，因此不会重复扣减已归零的中心仓。
            //
            // v1.8.32 P3-6：当前现场 100% 中心仓模式，本分支永远走不到（第一阶段已经扣完），
            // 等同于「死代码」。但只要任一部门持有非零结存，cascade 是必要兜底——绝不能因「今天没人用」
            // 顺手删掉。保留 + 在测试里强制构造「中心仓不足→级联扣部门」场景覆盖此路径。
            List<Map<String, Object>> holders = busStockMapper.listPositiveHolders(goodsId);
            for (Map<String, Object> holder : holders) {
                if (remaining.signum() <= 0) {
                    break;
                }
                Integer customerId = SqlRowReader.integerOrNull(SqlRowReader.get(holder, "customerId"));
                BigDecimal balance = SqlRowReader.decimalOrNull(SqlRowReader.get(holder, "number"));
                if (customerId == null || balance == null || balance.signum() <= 0) {
                    continue;
                }
                BigDecimal take = remaining.min(balance);
                if (busStockMapper.moveOut(goodsId, customerId, take) > 0) {
                    remaining = remaining.subtract(take);
                    log.info("中心仓结存不足，已从仓位 {} 级联扣减 {} 件（商品={}）",
                            customerId, take.stripTrailingZeros().toPlainString(), goodsId);
                }
            }
            if (remaining.signum() > 0) {
                // 走到这里说明 bus_stock 总量确实不够 —— 账实不符，必须人工核对，
                // 不能用"允许负库存"糊过去（那会让调拨守卫彻底失效）
                throw new BusinessException("商品（ID " + goodsId + "）部门结存合计不足，"
                        + "库存账实不符，请先执行库存结存校正（mysql/update_v147_stock_ledger.sql）后再操作");
            }
        }

    private void syncDesignatedDept(Integer goodsId, BigDecimal delta, Integer deptId) {
            if (delta.signum() > 0) {
                busStockMapper.moveIn(goodsId, deptId, delta);
                return;
            }
            BigDecimal need = delta.negate();
            if (busStockMapper.moveOut(goodsId, deptId, need) > 0) {
                return;
            }
            // 扣减失败：区分"该仓位从未持有该商品"与"持有但数量不足"，给出可读提示
            BigDecimal balance = busStockMapper.getBalance(goodsId, deptId);
            String deptName = resolveDeptName(deptId);
            if (balance == null || balance.signum() <= 0) {
                throw new BusinessException("发货仓位「" + deptName + "」没有该商品的结存，无法指定该仓位出库；"
                        + "请改选其它仓位，或使用「自动分配」由系统按结存扣减");
            }
            throw new BusinessException("发货仓位「" + deptName + "」结存不足：本次需要 "
                    + need.stripTrailingZeros().toPlainString() + " 件，该仓位当前仅 "
                    + balance.stripTrailingZeros().toPlainString() + " 件。请改选其它仓位，或先调拨补货");
        }

    private String resolveDeptName(Integer deptId) {
            if (deptId == null) {
                return "-";
            }
            if (CENTER_STOCK_CUSTOMER_ID == deptId) {
                return "总库(中心仓)";
            }
            try {
                Customer customer = customerMapper.selectById(deptId);
                if (customer != null && customer.getCustomername() != null
                        && !customer.getCustomername().isEmpty()) {
                    return customer.getCustomername();
                }
            } catch (Exception e) {
                log.warn("解析仓位名称失败（deptId={}），回退为ID展示: {}", deptId, e.getMessage());
            }
            return "ID " + deptId;
        }
}
