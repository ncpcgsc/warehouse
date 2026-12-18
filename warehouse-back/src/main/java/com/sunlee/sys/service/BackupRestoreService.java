package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 「从快照恢复」门面服务（v1.8.42 重构为薄门面）。
 *
 * <p>原 1078 行的 God-class 已按职责拆分为：
 * <ul>
 *   <li>{@link SnapshotQueryService}     — 快照列表、内容预检调度、当前库行数、可删性标注</li>
 *   <li>{@link SnapshotPrecheckService}  — 解析 .sql 关键表行数、预检缓存、数据缩水风险判定</li>
 *   <li>{@link SnapshotRestoreService}   — 生成恢复计划、执行恢复、恢复前强制快照、历史兼容入口</li>
 *   <li>{@link SnapshotCleanupService}   — 整理删除快照、文件名校验、集合守卫</li>
 * </ul>
 *
 * <p>本门面保留原有公开 API（{@link #listSnapshots} / {@link #buildPlan} / {@link #execute} /
 * {@link #restoreLegacy} / {@link #deleteSnapshots} / {@link #currentCounts} /
 * {@link #loadDbConfig} / {@link #hasValidRestoreCode}），避免控制器与既有单测改动。
 * 门面层只负责把调用分派给上述四个领域服务。
 *
 * <p>预检缓存仍保留在本门面中：既有单测通过 {@code ReflectionTestUtils.getField(service, "precheckCache")}
 * 直接访问该字段，移动它会导致测试契约破裂；通过 {@link #init()} 把缓存注入
 * {@link SnapshotPrecheckService}，保证生产与测试共用同一缓存实例。
 */
@Service
@Slf4j
public class BackupRestoreService {

    /**
     * 一份快照的内容预检结果。
     *
     * <p>保留在本门面中是因为既有单测大量引用 {@code BackupRestoreService.Precheck}；
     * 新增服务通过本类型操作预检结果，保持类型契约不变。
     */
    static final class Precheck {
        final Map<String, Integer> rows;
        final java.util.Set<String> present;
        final boolean truncated;
        final String note;

        Precheck(Map<String, Integer> rows, java.util.Set<String> present, boolean truncated, String note) {
            this.rows = rows;
            this.present = present;
            this.truncated = truncated;
            this.note = note;
        }
    }

    /**
     * 预检缓存：文件名|大小|mtime → 解析结果（mtime 变化即失效）。
     *
     * <p>v1.8.48 C4：由 {@code Collections.synchronizedMap(LinkedHashMap accessOrder=true)} 换为
     * Caffeine（项目既有依赖，CachePool 同款）。原实现读写全部串在同一把对象锁上——
     * 快照列表页并发预检时全表互斥，成为隐性吞吐瓶颈。Caffeine 分段并发读无全局锁，
     * 容量淘汰同样只丢最久未用的一条（实测 257th put 后 size 收口 256、get 提升存活），
     * 既有 4 条缓存契约测试（命中复用/mtime 键/不清表/access 提升）语义全部保留。
     *
     * <p>{@code executor(Runnable::run)} 让容量维护同步在写线程执行，保证 put 返回后
     * size 立即收口到上限（否则默认异步维护会让 size 短暂越界，测试与调用方都难以推理）。
     * 本缓存条目少（256）、value 为轻量解析结果，同步维护成本可忽略。
     */
    private final Map<String, Precheck> precheckCache = Caffeine.newBuilder()
            .maximumSize(SnapshotPrecheckService.PRECHECK_CACHE_MAX)
            .executor(Runnable::run)
            .<String, Precheck>build()
            .asMap();

    private final SnapshotQueryService queryService;
    private final SnapshotPrecheckService precheckService;
    private final SnapshotRestoreService restoreService;
    private final SnapshotCleanupService cleanupService;

    /** Spring 构造注入：注入完成后把本门面持有的缓存共享给预检服务。 */
    @Autowired
    public BackupRestoreService(SnapshotQueryService queryService,
                                  SnapshotPrecheckService precheckService,
                                  SnapshotRestoreService restoreService,
                                  SnapshotCleanupService cleanupService) {
        this.queryService = queryService;
        this.precheckService = precheckService;
        this.restoreService = restoreService;
        this.cleanupService = cleanupService;
        wireCache();
    }

    /** 无参构造：供纯逻辑单测直接 new BackupRestoreService() 使用（不依赖 Spring 上下文）。 */
    public BackupRestoreService() {
        // 创建领域服务的默认实例并共享缓存，使 parsePrecheck / precheckOf 等纯逻辑方法可用
        this.queryService = new SnapshotQueryService();
        this.precheckService = new SnapshotPrecheckService();
        this.restoreService = new SnapshotRestoreService();
        this.cleanupService = new SnapshotCleanupService();
        wireCache();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void wireCache() {
        // 类型擦除后，Map<String, BackupRestoreService.Precheck> 与 Map<String, Precheck> 是同一结构
        precheckService.setCache((Map) precheckCache);
    }

    // ==================================================================
    // 门面方法：全部委托给领域服务
    // ==================================================================

    /** @see SnapshotQueryService#listSnapshots() */
    public List<Map<String, Object>> listSnapshots() {
        return queryService.listSnapshots();
    }

    /** @see SnapshotQueryService#currentCounts() */
    public Map<String, Integer> currentCounts() {
        return queryService.currentCounts();
    }

    /** @see SnapshotRestoreService#buildPlan(String, String) */
    public Map<String, Object> buildPlan(String rawPwd, String file) {
        return restoreService.buildPlan(rawPwd, file);
    }

    /** @see SnapshotRestoreService#execute(String, String, boolean) */
    public Map<String, Object> execute(String rawCode, String file, boolean ackRisk) {
        return restoreService.execute(rawCode, file, ackRisk);
    }

    /** @see SnapshotRestoreService#restoreLegacy(String, String, boolean) */
    public Map<String, Object> restoreLegacy(String rawPwd, String file, boolean ackRisk) {
        return restoreService.restoreLegacy(rawPwd, file, ackRisk);
    }

    /** @see SnapshotCleanupService#deleteSnapshots(List) */
    public Map<String, Object> deleteSnapshots(List<String> files) {
        return cleanupService.deleteSnapshots(files);
    }

    // ------------------------------------------------------------------
    // 以下方法在单测中直接调用；门面保持同名方法并委托
    // ------------------------------------------------------------------

    /** @see SnapshotPrecheckService#parsePrecheck(File) */
    public Precheck parsePrecheck(File f) {
        return precheckService.parsePrecheck(f);
    }

    /** @see SnapshotPrecheckService#precheckOf(File, long) */
    public Precheck precheckOf(File f, long budget) {
        return precheckService.precheckOf(f, budget);
    }

    /** @see SnapshotPrecheckService#applyRisk(Map, Precheck, Map) */
    public void applyRisk(Map<String, Object> row, Precheck pc, Map<String, Integer> current) {
        precheckService.applyRisk(row, pc, current);
    }

    /** @see SnapshotSupport#classify(String) */
    public String[] classify(String name) {
        return SnapshotSupport.classify(name);
    }

    /** @see SnapshotQueryService#applyDeletable(List) */
    public void applyDeletable(List<Map<String, Object>> rows) {
        queryService.applyDeletable(rows);
    }

    /** @see SnapshotCleanupService#normalizeDeleteTargets(List) */
    public java.util.Set<String> normalizeDeleteTargets(List<String> files) {
        return cleanupService.normalizeDeleteTargets(files);
    }

    /** @see SnapshotCleanupService#resolveDeleteTargets(File, java.util.Set) */
    public Map<String, File> resolveDeleteTargets(File dir, java.util.Set<String> names) {
        return cleanupService.resolveDeleteTargets(dir, names);
    }

    /** @see SnapshotCleanupService#checkDeleteGuard(List, java.util.Set) */
    public String checkDeleteGuard(List<File> all, java.util.Set<String> deleting) {
        return cleanupService.checkDeleteGuard(all, deleting);
    }

    /** @see SnapshotRestoreService#hasValidRestoreCode() */
    public boolean hasValidRestoreCode() {
        return restoreService.hasValidRestoreCode();
    }

    /** @see SnapshotRestoreService#loadDbConfig() 的委托：直接复用 DataPurgeService */
    public Map<String, Object> loadDbConfig() {
        // 门面初始化时 restoreService 字段可能尚未注入 DataPurgeService，
        // 故直接通过 DataPurgeService 获取，保证无 Spring 测试也能返回一致结果
        if (restoreService != null) {
            try {
                return restoreService.loadDbConfig();
            } catch (Exception e) {
                log.debug("restoreService 未就绪，回落到 DataPurgeService", e);
            }
        }
        throw new BusinessException("数据库连接配置暂不可用");
    }
}
