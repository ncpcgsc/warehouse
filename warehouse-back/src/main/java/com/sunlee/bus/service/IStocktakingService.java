package com.sunlee.bus.service;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.enums.StocktakingStatusEnum;

import java.util.List;

/**
 * 库存盘点服务（账实核对与盈亏调账）。
 *
 * <p><b>业务定位</b>：盘点是本系统<strong>唯一会真实调整全局库存</strong>的流程。
 * 建单时对全部商品（含 0 库存商品，故能发现盘盈）快照账面数量
 * {@code booknumber} → 录入实盘数 {@code realnumber} → 提交 → 库管员审核按
 * {@code diff = real - book} 逐个商品原子调账。
 *
 * <p><b>状态流转</b>（见 {@link StocktakingStatusEnum}）：
 * <pre>
 *   0 草稿 ──提交──&gt; 1 待审核 ──审核（按盈亏调账）──&gt; 2 已审核（终态）
 *     │                │
 *     └────作废────────┘──&gt; 3 已作废（终态，不调整库存）
 * </pre>
 *
 * <p><b>并发约定</b>：会改变状态的方法（提交/审核/作废）一律通过
 * {@code StocktakingMapper#claimSubmit}/{@code claimAudit}/{@code claimVoid} 原子抢占，
 * 受影响行数为 0 即表示"已被其他线程处理"，直接抛业务异常。尤其 {@code claimAudit} 必须原子，
 * 否则并发双审核会导致库存<strong>重复调账</strong>。
 *
 * <p><b>异常约定</b>：参数/状态校验失败一律抛
 * {@link com.sunlee.sys.exception.BusinessException}，
 * 由 Controller 捕获后原样返回给前端，不会落到全局兜底变成"系统繁忙"。
 *
 * @author sunlee
 */
public interface IStocktakingService extends IService<Stocktaking> {

    /**
     * 新建盘点单：快照当前全部在库商品的账面数量，生成明细（status=0 草稿）
     */
    void saveStocktaking(Stocktaking stocktaking);

    /**
     * 分页查询盘点单
     */
    IPage<Stocktaking> loadAllStocktaking(Integer page, Integer limit, Integer status);

    /**
     * 查询单个盘点单的明细
     */
    List<com.sunlee.bus.entity.StocktakingItem> loadStocktakingItems(Integer stocktakingid);

    /**
     * 录入/修改实盘数量（仅草稿状态允许）
     */
    void updateRealNumber(Integer id, Integer itemId, BigDecimal realNumber, String operator);

    /**
     * 未盘明细按账面数量填充（v1.7.1：「实盘数量默认为账面数量」）。
     *
     * <p>仅填充 realnumber IS NULL 的明细，已手工录入的行保持不动；
     * 仅草稿状态允许。前端在弹窗内提供一键填充按钮，填完后仍可逐行修改例外值。
     *
     * @param id 盘点单ID
     * @return 本次被填充的明细行数
     */
    int fillRealByBook(Integer id);

    /**
     * 提交盘点单：草稿 → 待审核（原子抢占）
     */
    void submitStocktaking(Integer id, String stockuser);

    /**
     * 库管员审核：待审核 → 已审核（原子抢占），按盈亏差额原子调整库存
     */
    void auditStocktaking(Integer id, String operateperson);

    /**
     * 作废盘点单：草稿/待审核 → 已作废（原子抢占），不动库存
     */
    void voidStocktaking(Integer id, String operateperson);

    /**
     * 删除盘点单（仅草稿状态可删）
     */
    void deleteStocktaking(Integer id);
}
