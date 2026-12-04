package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.mapper.OperationLogMapper;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.OperationLogVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

@Service
@Transactional
public class OperationLogServiceImpl extends ServiceImpl<OperationLogMapper, OperationLog> implements IOperationLogService {

    /** A-01 第二批：操作日志分页查询条件下沉，Q-03 的 eq/likeRight 语义逐字保留。 */
    @Override
    public IPage<OperationLog> pageByCondition(long pageNo, long limit, OperationLogVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：type 等值、module/operateperson 前缀匹配、operatetime 闭区间 + 倒序。 */
    static QueryWrapper<OperationLog> buildCondition(OperationLogVo vo) {
        QueryWrapper<OperationLog> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(StringUtils.isNotBlank(vo.getType()), "type", vo.getType());
            qw.likeRight(StringUtils.isNotBlank(vo.getModule()), "module", vo.getModule());
            qw.likeRight(StringUtils.isNotBlank(vo.getOperateperson()), "operateperson", vo.getOperateperson());
            qw.ge(vo.getStartTime() != null, "operatetime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "operatetime", vo.getEndTime());
        }
        qw.orderByDesc("operatetime");
        return qw;
    }

    /**
     * 统一的操作日志落库入口：消除各 Controller 中重复的 6 行实体组装样板。
     * 注意：日志失败不应阻断主业务，调用方无需 try-catch（如需隔离可自行包裹）。
     */
    @Override
    public void record(String type, String module, String description, String operator) {
        OperationLog opLog = new OperationLog();
        opLog.setType(type);
        opLog.setModule(module);
        opLog.setDescription(description);
        opLog.setOperateperson(operator != null ? operator : "未知用户");
        opLog.setOperatetime(new Date());
        this.save(opLog);
    }

    /**
     * 独立事务写入操作日志（REQUIRES_NEW）。
     *
     * <p>必须显式声明 {@code propagation = REQUIRES_NEW}：类级 {@code @Transactional}
     * 是默认的 REQUIRED，在已有事务中调用会直接加入主事务，日志失败会把主事务
     * 标记成 rollback-only，最终导致主业务被回滚。
     *
     * <p><b>v1.8.51 / CON-11</b>：{@link com.sunlee.bus.support.OperationLogSupport#write}
     * 已改为「事务结束后 + 有界线程池异步写」，<b>不再走本方法</b> —— 在主事务内
     * REQUIRES_NEW 会挂起外层事务再借第 2 条连接，而外层仍持有行锁，≥20 并发时
     * 会耗尽 {@code max-active=20} 的连接池并反向抬高锁等待超时。
     * 本方法保留为公共 API（供确实需要「立即、独立事务落库」的调用方/未来扩展使用），
     * 但常规操作日志请统一走 {@code OperationLogSupport#write}。
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordInNewTransaction(String type, String module, String description, String operator) {
        record(type, module, description, operator);
    }
}
