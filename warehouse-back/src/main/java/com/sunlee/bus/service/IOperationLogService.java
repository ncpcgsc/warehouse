package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.vo.OperationLogVo;

public interface IOperationLogService extends IService<OperationLog> {

    /** A-01 第二批：操作日志分页查询条件下沉（Q-03 的 eq/likeRight 语义原样保留）。 */
    IPage<OperationLog> pageByCondition(long pageNo, long limit, OperationLogVo vo);

    /**
     * 记录一条操作日志（各 Controller 增删改接口的统一入口）。
     * 内部自动填充操作时间，并在操作人为空时兜底为「未知用户」。
     *
     * @param type        操作类型（如：添加 / 修改 / 删除 / 导入）
     * @param module      所属模块（如：商品进货 / 出库管理）
     * @param description 操作描述（业务细节，含单据 ID / 数量等）
     * @param operator    操作人姓名；可为 null，null 时记录「未知用户」
     */
    void record(String type, String module, String description, String operator);

    /**
     * 在<b>独立事务</b>中记录一条操作日志（REQUIRES_NEW）。
     *
     * <p>用途：主业务流程（调拨审核 / 盘点审核 / 领料确认等）处于自己的事务中时，
     * 若日志写入直接 {@code save}，会加入主事务；一旦日志表写入抛异常，
     * 主事务被标记为 rollback-only，外层即便 catch 掉，最终提交仍会抛
     * {@code UnexpectedRollbackException} → <b>主业务被整体回滚</b>，
     * 与「日志失败不阻断主业务」的设计意图完全相反。
     *
     * <p>本方法挂起当前事务、另起事务写入：成功与否都不影响调用方事务。
     *
     * @param type        操作类型
     * @param module      所属模块
     * @param description 操作描述
     * @param operator    操作人姓名；为 null 时兜底为「未知用户」
     */
    void recordInNewTransaction(String type, String module, String description, String operator);
}
