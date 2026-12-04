package com.sunlee.bus.service;

import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.vo.OutboundVo;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-04-20
 */
public interface IOutboundService extends IService<Outbound> {

    /** A-01 第二批：出库列表查询条件下沉（导出端点条件不同，保持原样）。 */
    IPage<Outbound> pageByCondition(long pageNo, long limit, OutboundVo vo);

    /**
     * 删除销售记录并级联删除相关退货记录
     * @param id 销售单ID
     */
    void deleteSales(String id);

    /**
     * v1.8.33 <b>按月份导入</b>：先清空本次涉及月份的全部出库单据（软删 + 净额冲销库存），
     * 再逐行写入新数据。
     *
     * <p><b>原子性</b>：清空与写入在同一事务内，任一行失败整批回滚
     * —— 不会出现「旧的已清空、新的没导进」的丢数据中间态。
     *
     * <p><b>净额口径</b>：每张被清空单据按 {@code 出库数量 − 已退库数量} 冲销，
     * 与 {@link #deleteSales(String)} 一致，避免已退库部分被重复加回。
     *
     * <p><b>deptid 同源（v1.8.31 C-01）</b>：冲销按每张单据<b>各自的 deptid</b> 分组回加。
     * 若合并后统一走 4 参（中心仓优先级联），"原单从部门 X 指定仓位扣减"的货会被加回中心仓，
     * 部门 X 结存永久少记、中心仓多记，而商品总数不变 ⇒ 恒等式① 查不出来。
     *
     * @param rows 待写入的出库单；每行的 {@code month} 必须已解析为合法月份
     * @return 本次被清空的历史出库单行数（0 表示该月份原本无数据）
     * @throws com.sunlee.sys.exception.BusinessException 月份非法 / 涉及月份数超上限 /
     *                                                    并发冲突 / 任一行校验失败（整批回滚）
     */
    int importReplaceByMonths(List<Outbound> rows);

    /**
     * 新增出库记录，并显式指定库存流水的变动类型。
     *
     * <p>用于区分出库的业务来源：直接出库记为
     * {@link StockChangeTypeEnum#OUTBOUND}，领料确认出库记为
     * {@link StockChangeTypeEnum#REQUISITION}。
     * 两者共用 {@link #save(Outbound)} 的库存校验与扣减逻辑，仅流水类型不同。
     *
     * @param entity     出库实体
     * @param changeType 库存流水的变动类型
     * @return 是否保存成功
     */
    boolean saveWithType(Outbound entity, StockChangeTypeEnum changeType);

    /**
     * 批量出库（v1.8.10）：同一领用部门一次性出库多种商品。
     *
     * <p>整单字段（领用部门/发货仓位/付款方式/出库时间/备注）+ 明细 1~100 行；
     * 在同一事务内逐行调用 {@link #save(Outbound)}（完整复用既有校验、CK 单号生成
     * 与 adjustStock 扣减），任一行校验失败整批回滚。同批各行共享批次号
     * （前缀 CB，写入 {@code bus_sales.batchno}）。
     *
     * @param vo       批量出库提交体
     * @param operator 操作人（当前登录用户名，写入每行 operateperson）
     * @return 批次号
     */
    String saveMultiGoodsOutbound(com.sunlee.bus.vo.OutboundBatchVo vo, String operator);
}
