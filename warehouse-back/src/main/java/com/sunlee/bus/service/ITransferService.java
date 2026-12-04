package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.enums.TransferStatusEnum;

import java.util.List;

/**
 * 库存调拨服务（部门间备件<strong>真实移库</strong>，基于 {@code bus_stock} 部门结存）。
 *
 * <p><b>业务定位</b>：调拨基于部门结存表 {@code bus_stock} 做<strong>真实零和移库</strong>——
 * 审核执行时从调出部门实时扣减、向调入部门实时增加（余额不足则整单回滚）。
 * 该动作是公司内部 custody 转移，<strong>不改变公司总量</strong> {@code bus_goods.number}。
 * 建单时快照调出部门余额到 {@code TransferItem.bookstock}，执行时据此识别
 * 「建单→执行期间」的库存变动并写操作日志冲销记录（对称盘点 {@code booknumber}）。
 *
 * <p><b>并发约定</b>：所有会改变状态的方法都通过
 * {@code UPDATE ... WHERE id = ? AND status = ?} 的原子抢占实现，
 * 受影响行数为 0 即表示"已被其他线程处理"，直接抛业务异常，绝不允许"先查后改"。
 *
 * <p><b>异常约定</b>：参数/状态校验失败一律抛
 * {@link com.sunlee.sys.exception.BusinessException}，
 * 由 Controller 捕获后原样返回给前端，不会落到全局兜底变成"系统繁忙"。
 *
 * @see TransferStatusEnum 状态取值
 * @author sunlee
 */
public interface ITransferService extends IService<Transfer> {

    /**
     * 发起调拨（含明细校验与落库）。
     *
     * <p>校验项：调出/调入部门必选且不能相同、明细非空、商品ID与数量合法（数量 &gt; 0）、商品必须存在。
     *
     * @param transfer 调拨单主体，{@code items} 为明细列表
     * @throws com.sunlee.sys.exception.BusinessException 校验不通过
     */
    void saveTransfer(Transfer transfer);

    /**
     * 分页查询调拨单。
     *
     * <p><b>数据权限</b>：超级管理员与持有 {@code transfer:execute} 权限的库管员可看全部；
     * 其余用户强制限定为"调出方或调入方是自己部门"的单据。
     *
     * @param page        页码，从 1 开始；为 null 时取 1
     * @param limit       每页条数；为 null 时取 10
     * @param customerid  按部门过滤（库管员视角可用），为 null 时按数据权限自动收敛
     * @param status      按状态过滤，见 {@link TransferStatusEnum}；为 null 时不过滤
     * @return 分页结果，记录中已填充调出/调入部门名称
     */
    IPage<Transfer> loadAllTransfer(Integer page, Integer limit, Integer customerid, Integer status);

    /**
     * 查询单个调拨单的明细（含商品名称/编码/规格填充）。
     *
     * @param transferid 调拨单ID
     * @return 明细列表；无明细时返回空列表（永不返回 null）
     */
    List<TransferItem> loadTransferItems(Integer transferid);

    /**
     * 库管员审核执行（原子抢占 {@code status 0 → 1}，并校验明细商品均存在）。
     *
     * @param id             调拨单ID
     * @param operateperson  操作人姓名
     * @throws com.sunlee.sys.exception.BusinessException 单据不存在 / 已处理 / 无明细 / 商品不存在
     */
    void executeTransfer(Integer id, String operateperson);

    /**
     * 库管员驳回（原子抢占 {@code status 0 → 2}）。
     *
     * @param id             调拨单ID
     * @param operateperson  操作人姓名
     * @param reason         驳回原因，可为 null（落库时原样保存）
     * @throws com.sunlee.sys.exception.BusinessException 单据已被其它线程处理
     */
    void rejectTransfer(Integer id, String operateperson, String reason);

    /**
     * 删除调拨单（仅"待审核"状态可删，同时级联删除明细）。
     *
     * @param id 调拨单ID
     * @throws com.sunlee.sys.exception.BusinessException 单据不存在或状态不允许删除
     */
    void deleteTransfer(Integer id);
}
