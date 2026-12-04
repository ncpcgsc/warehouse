package com.sunlee.bus.service.impl;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.InventorySnapshot;
import com.sunlee.bus.mapper.InventorySnapshotMapper;
import com.sunlee.bus.service.IInventorySnapshotService;
import com.sunlee.bus.vo.InventorySnapshotVo;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class InventorySnapshotServiceImpl extends ServiceImpl<InventorySnapshotMapper, InventorySnapshot>
        implements IInventorySnapshotService {

    /** A-01 第二批：仅管理页 loadAll 下沉；导出端点的范围闸门/LIMIT/行数上限仍留 Controller。 */
    @Override
    public IPage<InventorySnapshot> pageByCondition(long pageNo, long limit, InventorySnapshotVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /**
     * 纯函数：快照日期等值、月份前缀、编码/名称/供应商转义模糊、按库存数量倒序。
     *
     * <p>字面列名沿用原 Controller（{@code snapshot_date} / {@code stock_quantity}），
     * keyword 的 LIKE 转义也逐字保留；导出路径不调用本方法。
     */
    static QueryWrapper<InventorySnapshot> buildCondition(InventorySnapshotVo vo) {
        QueryWrapper<InventorySnapshot> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getSnapshotDate() != null && !vo.getSnapshotDate().isEmpty(),
                    "snapshot_date", vo.getSnapshotDate());
            if (vo.getMonth() != null && !vo.getMonth().isEmpty()) {
                qw.likeRight("snapshot_date", vo.getMonth().trim());
            }
            if (vo.getKeyword() != null && !vo.getKeyword().trim().isEmpty()) {
                String kw = vo.getKeyword().trim();
                String kwEscaped = kw.replace("\\", "\\\\")
                        .replace("%", "\\%")
                        .replace("_", "\\_");
                qw.and(w -> w.like("productcode", kwEscaped)
                        .or().like("goodsname", kwEscaped)
                        .or().like("providername", kwEscaped));
            }
        }
        qw.orderByDesc("stock_quantity");
        return qw;
    }

    @Override
    public List<String> loadAllSnapshotDates() {
        return baseMapper.selectDistinctDates();
    }

    @Override
    public List<Map<String, Object>> loadMonthSummaries(String month) {
        return baseMapper.selectMonthSummaries(month);
    }

    @Override
    @Transactional
    public long deleteSnapshotByDate(String snapshotDate) {
        if (snapshotDate == null || snapshotDate.isEmpty()) {
            throw new BusinessException("快照日期不能为空");
        }
        // v1.8.32 P3-2：手动删除同样需要命名锁串行化，否则与月底定时任务/另一个手动生成
        // 之间存在「删除时正好有人在 insert」的竞态（删除已完成、随后被并发插入覆盖或反向）。
        // 复用 generateMonthlySnapshot 的命名锁命名规范：inventory_snapshot_<date>
        String lockName = "inventory_snapshot_" + snapshotDate;
        Integer locked = baseMapper.trySnapshotLock(lockName);
        if (locked == null || locked != 1) {
            throw new BusinessException("该日期的库存快照正在处理中（生成/删除），请稍后重试");
        }
        try {
            // 删除前显式 SQL 计数：既给前端回显行数，也避免对不存在的日期空删（幽灵操作）
            long existing = baseMapper.countBySnapshotDate(snapshotDate);
            if (existing == 0) {
                throw new BusinessException("该日期没有库存快照，可能已被删除，请刷新列表后重试");
            }
            int deleted = baseMapper.deleteBySnapshotDate(snapshotDate);
            log.info("[库存快照] 手动删除快照 date={} rows={}", snapshotDate, deleted);
            return deleted;
        } finally {
            // C-04 专题：提交后再释放（详见 releaseLockAfterTransaction 注释）
            releaseLockAfterTransaction(lockName);
        }
    }

    @Override
    @Transactional
    public void generateMonthlySnapshot(String snapshotDate) {
        if (snapshotDate == null || snapshotDate.isEmpty()) {
            throw new BusinessException("快照日期不能为空");
        }
        generateWithinNamedLock(snapshotDate, false);
    }

    /**
     * v1.8.6：月末快照缺失补生成（幂等，只补缺不动已有行）。
     *
     * <p><b>v1.8.53 候选 / C-04：存在性检查已移入命名锁内并在锁内复查。</b>
     * 原实现在<b>锁外</b> count、锁内不复查：两个入口（每日 00:40 补检 + 启动补检）
     * 可以同时判定「缺失」，后进者排队等锁时前进者已生成完毕，但后进者拿锁后仍无条件
     * 执行 delete-then-insert 把该日期重算一遍 —— 既是无谓开销，也违背「只补缺不动
     * 已有行」的契约（期间库存已变化时，重算口径还可能与留档不一致）。现在检查与重建
     * 在同一把 {@code inventory_snapshot_<date>} 锁下串行，后进者锁内复查直接返回 false。
     *
     * <p><b>v1.8.22（P1-2 事务失效修复）：本方法必须自己声明 {@code @Transactional}。</b>
     * 生成逻辑现下沉到<b>私有</b>方法 {@code generateWithinNamedLock}（不再有 this 自调用
     * 绕过代理的问题）：本方法开启外层事务，检查、删、插、释放锁全在同一事务连接内，
     * 与 {@link #generateMonthlySnapshot} 直连入口的事务边界一致。不要改回「注入自身代理
     * 后再调用」的写法——那会让存在性检查与生成分处两个事务，中间重新出现并发窗口。
     *
     * <p><b>本批未消除的残留（登记待专题处理，勿虚报已修）：</b>
     * {@code RELEASE_LOCK} 仍在 {@code finally} 中，早于外层事务 COMMIT。要真正把释放挪到
     * 提交之后，需 {@code TransactionSynchronization.afterCommit} 或「DB 唯一约束 +
     * 幂等插入」，二者都涉及连接级锁与事务同步的运行时行为，按红线 67 必须在隔离环境
     * 做并发实测后才能改动；本批按「碎片化、低风险」原则只落锁内复查这一确定正确的部分。
     * 残留窗口由「补检入口锁内复查 + 手动生成本就是显式重建」把后果限制为最多一次重算。
     */
    @Override
    @Transactional
    public boolean generateMonthEndSnapshotIfAbsent(String snapshotDate) {
        if (snapshotDate == null || snapshotDate.isEmpty()) {
            throw new BusinessException("快照日期不能为空");
        }
        return generateWithinNamedLock(snapshotDate, true);
    }

    /**
     * v1.8.53 候选 / C-04：命名锁内的唯一生成入口，手动生成与启动/定时补检共用，
     * 避免两处各自维护一份「加锁 → 删 → 插 → 解锁」而漂移。
     *
     * <p>并发幂等：同日期的并发生成（手动触发 vs 月底定时任务 vs 启动补检）由
     * MariaDB 命名锁串行化；不同日期锁名不同、互不阻塞。先删后插在同一事务内完成，
     * 失败整体回滚，不产生半成品数据；重复生成是「重建」而非「叠加」，不会累积重复行。
     *
     * @param onlyIfAbsent true = 锁内复查存在即返回 false（补检语义）；false = 显式重建
     * @return 是否实际执行了重建
     */
    private boolean generateWithinNamedLock(String snapshotDate, boolean onlyIfAbsent) {
        String lockName = "inventory_snapshot_" + snapshotDate;
        Integer locked = baseMapper.trySnapshotLock(lockName);
        if (locked == null || locked != 1) {
            throw new BusinessException("该日期的库存快照正在生成中，请稍后重试");
        }
        try {
            if (onlyIfAbsent) {
                // 显式 SQL 计数（勿改回 LambdaQueryWrapper：启动早期阶段列名解析不可靠，
                // 曾把存在 2774 行的 2026-09-30 判成"缺失"而触发无谓重建，见 Mapper 注释）。
                // ★ C-04：必须在锁内、且在 delete 之前复查。
                if (baseMapper.countBySnapshotDate(snapshotDate) > 0) {
                    return false;
                }
            }
            baseMapper.deleteBySnapshotDate(snapshotDate);
            baseMapper.generateSnapshot(snapshotDate);
            return true;
        } finally {
            releaseLockAfterTransaction(lockName);
        }
    }

    /**
     * C-04 专题：把命名锁的释放从「方法 finally（早于外层 COMMIT）」挪到事务提交/回滚之后，
     * 消除「锁已释放但本事务尚未提交，后来者拿锁后看不到未提交行而误判缺失」的窗口。
     *
     * <p><b>窗口实测（红线 67，MariaDB 12.2.2）</b>：两连接对照实验证明当前写法确实存在竞态——
     * T1 GET_LOCK → INSERT(未提交) → RELEASE_LOCK → 延时 → COMMIT 时，T2 在同一窗口 GET_LOCK
     * 成功（返回 1）但 {@code SELECT COUNT(*)} 看不到 T1 的未提交行（RR 快照读 = 0）；
     * 补检入口据此会误判「缺失」而重建。改为先 COMMIT 再 RELEASE 后，T2 同样抢到锁但看到 1 行。
     *
     * <p><b>连接归属实测</b>：Spring 在 {@code processCommit} 中于连接归还前触发 afterCommit；
     * 用 TransactionTemplate 真实提交路径验证：afterCommit 内经 MyBatis mapper 调
     * {@code RELEASE_LOCK} 的 CONNECTION_ID 与 GET_LOCK 相同、返回 1，另一连接可立即抢到同名锁
     * （见 {@code C04TimingProbeTest}）。因此 afterCommit 释放是安全的。
     *
     * <p>释放时机分三路：
     * <ol>
     *   <li>事务正常提交 → afterCommit 释放（关闭窗口）；</li>
     *   <li>事务回滚 → afterCompletion(非 COMMITTED) 释放（防连接带锁回池）；</li>
     *   <li>无事务上下文 → 立即释放（保持旧行为，C-04 只要求消除事务内的窗口）。</li>
     * </ol>
     * 两条回调都只释放一次：Spring 对同一次事务只触发 afterCommit 或 afterCompletion 之一
     * （COMMITTED 时 afterCompletion 也被调用，但此处显式跳过，避免重复释放）。
     */
    private void releaseLockAfterTransaction(String lockName) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    doRelease(lockName);
                }

                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        doRelease(lockName);
                    }
                }
            });
        } else {
            doRelease(lockName);
        }
    }

    /** 实际释放命名锁并检查返回值；释放失败只告警（GET_LOCK 是连接级锁，失败会让池化连接带锁） */
    private void doRelease(String lockName) {
        Integer released = baseMapper.releaseSnapshotLock(lockName);
        if (released == null || released != 1) {
            log.warn("快照命名锁释放未确认成功（lockName={}，返回={}），"
                    + "该连接归还池后同名生成请求可能短暂等待", lockName, released);
        }
    }
}
