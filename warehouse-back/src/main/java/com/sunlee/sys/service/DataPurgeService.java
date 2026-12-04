package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「清空数据」服务（v1.8.24 新增）：在「备份/恢复数据」页面内提供全量业务数据清零能力。
 *
 * <p><b>与命令行工具 {@code purge_all_data.py} 的关系</b>：两者范围与闸门口径一致
 * （同一份 {@link ExcelDataSchema#PURGE_SCOPE}），区别是这里面向 Web 场景做了
 * 二次确认与强制快照，命令行工具保留给运维在停机窗口使用。
 *
 * <p><b>安全设计（三道闸门，缺一不可）</b>：
 * <ol>
 *   <li><b>登录密码</b>：{@link #buildPlan} 阶段调用
 *       {@link PasswordVerifyService#matchesCurrentUser}，与登录同口径校验；</li>
 *   <li><b>一次性随机确认码</b>：服务端 {@link OneTimeCodeService} 生成 6 位数字，绑定当前用户、
 *       {@value OneTimeCodeService#CODE_TTL_SECONDS} 秒有效、{@link #execute} 时一次性消费；
 *       页面公开展示该码，操作者必须回填才放行——把"误点一次鼠标"的成本提高到"必须主动看码并输入"；</li>
 *   <li><b>强制快照</b>：{@link #execute} 先做一次全库 {@code mariadb-dump}
 *       （{@code pre-purge_时间戳.sql}），<b>快照失败即中止清空</b>——
 *       与「恢复数据」同口径，宁可拒绝执行也不留无兜底的空库。</li>
 * </ol>
 *
 * <p><b>v1.8.26 改动</b>：确认码的生成/校验/消费已抽到 {@link OneTimeCodeService}，
 * 由本服务与 {@link BackupRestoreService}（从快照恢复）共用，并以
 * {@link OneTimeCodeService#SCOPE_PURGE} 做命名空间隔离 —— 两个功能的码互不通用，
 * 否则"为清空生成的码"可以拿去执行恢复，绕过恢复侧的第一道密码闸门。
 * 本服务对外行为（返回结构、提示文案、消费语义）保持不变。
 *
 * <p><b>事务口径（项目红线 27 / 30 / 31）</b>：
 * <ul>
 *   <li>清空用 <b>TransactionTemplate 编程式事务</b>而非 {@code @Transactional} 注解：
 *       快照（外部进程，可能耗时数十秒）必须在事务外完成，若把快照与 DELETE 放进同一个
 *       AOP 事务会长时间占用连接；编程式事务同时天然规避"同类 this. 自调用导致注解失效"；</li>
 *   <li>清空语句一律 <b>DELETE</b>（TRUNCATE 是 DDL，隐式提交不可回滚）；</li>
 *   <li>{@code SET FOREIGN_KEY_CHECKS=0} 与 DELETE 必须在<b>同一连接、同一批次</b>执行
 *       （MariaDB 会话级变量不跨 JDBC 调用保留），故走
 *       {@code jdbcTemplate.execute(ConnectionCallback)} 取事务绑定连接
 *       （实现见 {@link PurgeSqlExecutor}）。</li>
 * </ul>
 *
 * <p><b>v1.8.60 / Nit-2 拆分</b>：本类收敛为<b>编排者</b>——三道闸门、事务边界、结果组装；
 * 只读查询 / 目标展开 / 引用守卫 / 事后校验 / 恒等式回显抽到 {@link PurgeQuerySupport}，
 * 事务内 DELETE（含表名白名单闸门）抽到 {@link PurgeSqlExecutor}。
 * 对外 public 方法签名与返回结构<b>零变化</b>（{@code DataPurgeController}、
 * {@code SnapshotQueryService}、{@code SnapshotRestoreService} 依赖它们）。
 *
 * @Author: sunlee
 * @Date: 2026/01/15
 */
@Service
@Slf4j
public class DataPurgeService {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private PasswordVerifyService passwordVerifyService;

    /** 复用「导入前快照」同一套 dump 机制（单库导出，不带 --databases） */
    @Autowired
    private DataExcelService dataExcelService;

    /** v1.8.26：一次性确认码已抽为共享服务，与「从快照恢复」复用同一实现 */
    @Autowired
    private OneTimeCodeService oneTimeCodeService;

    /** v1.8.51 / CON-08·CON-09：与导入/恢复共用同一把维护闸门 */
    @Autowired
    private MaintenanceGate maintenanceGate;

    /** v1.8.60 / Nit-2：只读查询、目标展开、引用守卫、事后校验、恒等式回显 */
    @Autowired
    private PurgeQuerySupport purgeQuerySupport;

    // ==================================================================
    // 一、生成清空计划（第一道闸门：登录密码）
    // ==================================================================

    /**
     * 校验登录密码 → 生成一次性确认码 → 返回连接配置、待清空表清单与各表当前行数。
     *
     * @param rawPwd 操作者本人登录密码（明文，由前端传来，仅用于比对，不落库不记日志）
     * @return 计划信息：{@code db}（连接配置，密码脱敏）、{@code tables}（表名+中文名+当前行数）、
     *         {@code confirmCode}（6 位随机码）、{@code expireSeconds}
     */
    public Map<String, Object> buildPlan(String rawPwd) {
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            throw new BusinessException("登录状态已失效，请重新登录后再试");
        }
        if (rawPwd == null || rawPwd.isEmpty()) {
            throw new BusinessException("请输入登录密码");
        }
        // 第一道闸门：与 LoginController#login 完全同口径（旧 MD5 迭代 + 新 PBKDF2 双兼容）
        if (!passwordVerifyService.matchesCurrentUser(rawPwd)) {
            log.warn("[清空数据] 登录密码校验失败 userId={}", user.getId());
            throw new BusinessException("登录密码不正确，请重新输入");
        }

        // 第二道闸门：生成一次性确认码（覆盖同用户的旧码；scope=purge 与恢复功能隔离）
        String code = oneTimeCodeService.issue(OneTimeCodeService.SCOPE_PURGE, user.getId());

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("db", loadDbConfig());
        plan.put("targets", describeTargets());
        plan.put("confirmCode", code);
        plan.put("expireSeconds", OneTimeCodeService.CODE_TTL_SECONDS);
        plan.put("purgeScopeNote", ExcelDataSchema.PURGE_SCOPE_NOTE);
        return plan;
    }

    // ==================================================================
    // 二、执行清空（第二道闸门：确认码；第三道闸门：强制快照）
    // ==================================================================

    /**
     * 执行<b>选择性</b>清空（v1.8.41）。校验顺序：登录态 → 目标校验 → 确认码 →
     * 表展开 → 引用守卫 → 强制快照 → 事务内选择性 DELETE → 事后校验。
     *
     * @param rawCode 操作者回填的 6 位确认码
     * @param targets 前端多选的清除目标 key 列表（{@link ExcelDataSchema#PURGE_TARGETS}）
     * @return 结果信息：{@code targets}、{@code snapshot}、{@code cleared}（各表删除行数）、
     *         {@code goodsNumberZeroed}（联动清交易时商品数量是否归零）、{@code identity}（恒等式复核）
     */
    public Map<String, Object> execute(String rawCode, List<String> targets) {
        // v1.8.51 / CON-08·CON-09：确认码消费、引用守卫、行数计数、快照、清库事务
        // 全部落在同一临界区。原先守卫/计数/快照在事务外，与事务内 DELETE 之间存在
        // 并发写入窗口；维护模式下新写被拒、已在途写排空，守卫读到的是稳定状态。
        return maintenanceGate.runExclusive("清空业务数据", () -> doExecute(rawCode, targets));
    }

    private Map<String, Object> doExecute(String rawCode, List<String> targets) {
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            throw new BusinessException("登录状态已失效，请重新登录后再试");
        }

        // --- 目标校验：去重、去空、只保留合法 key ---
        List<String> validTargets = purgeQuerySupport.normalizeTargets(targets);
        if (validTargets.isEmpty()) {
            throw new BusinessException("请至少选择一类要清除的数据");
        }

        // --- 第二道闸门：确认码（一次性消费，超时需重新生成；不通过即抛异常）---
        oneTimeCodeService.consume(OneTimeCodeService.SCOPE_PURGE, user.getId(), rawCode);

        // --- 表展开：由勾选类别确定「实际要 DELETE 的表集合」+「是否联动清交易」---
        boolean tradeLinked = validTargets.contains("inport") || validTargets.contains("sales");
        Set<String> deleteTables = purgeQuerySupport.expandTables(validTargets, tradeLinked);

        // --- 引用守卫（主数据类：清产品/供应商/部门前必须无有效引用）---
        purgeQuerySupport.guardReferences(validTargets, deleteTables);

        // --- 记录清空前各表行数（用于结果回显与"是否真的清干净"的事后校验）---
        Map<String, Integer> before = new LinkedHashMap<>();
        for (String t : deleteTables) {
            before.put(t, purgeQuerySupport.countRows(t));
        }

        // --- 第三道闸门：强制快照，失败即中止（与 DataBackupController#restore 同口径）---
        String snapshot = dataExcelService.snapshotCurrentDb("pre-purge");
        if (snapshot == null) {
            // 快照失败绝不继续：否则清空后没有任何可回退的凭据
            throw new BusinessException("清空前自动备份失败，已中止清空操作（未修改任何数据）。"
                    + "请检查磁盘空间与 backup 目录权限后重试；紧急情况下可先用 backup.bat 手工备份。");
        }
        log.warn("[清空数据] 确认码校验通过，开始选择性清空 userId={} targets={} snapshot={} before={}",
                user.getId(), validTargets, snapshot, before);

        // --- 事务内清空（编程式事务：规避 AOP 自调用失效，且快照已在事务外完成）---
        // 联动清交易但未删商品表时，需把商品库存数量归零（账本恒等式两侧均归 0）
        boolean zeroGoodsNumber = tradeLinked && !deleteTables.contains("bus_goods");
        Map<String, Object> cleared = transactionTemplate.execute(status -> {
            Map<String, Object> r = new LinkedHashMap<>();
            try {
                r.put("deleted", purgeSelected(new ArrayList<>(deleteTables), zeroGoodsNumber));
                r.put("goodsNumberZeroed", zeroGoodsNumber);
                purgeQuerySupport.verifyCleared(deleteTables, tradeLinked);
                // v1.8.53 / C-01：purgeSelected 用裸 JDBC DELETE / UPDATE bus_goods SET number=0，
                // 不经过缓存切面；提交后整体失效业务主数据缓存，避免清空后仍读到旧数量。
                com.sunlee.sys.cache.CachePool.evictBusinessAfterCommit();
            } catch (RuntimeException ex) {
                status.setRollbackOnly();
                throw ex;
            }
            return r;
        });
        if (cleared == null) {
            // transactionTemplate 不会返回 null，除非被 setRollbackOnly 后仍正常返回；
            // 防御性处理，避免把"未执行"当成"执行成功"
            throw new BusinessException("清空操作未生效（事务未提交），请重试或改用命令行工具");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targets", validTargets);
        result.put("snapshot", snapshot);
        result.put("cleared", cleared.get("deleted"));
        if (Boolean.TRUE.equals(cleared.get("goodsNumberZeroed"))) {
            result.put("goodsNumberZeroed", true);
        }
        result.put("before", before);
        result.put("identity", purgeQuerySupport.identity());
        log.warn("[清空数据] 清空完成 userId={} cleared={} identity={}",
                user.getId(), cleared.get("deleted"), result.get("identity"));
        return result;
    }

    // ==================================================================
    // 三、对外只读门面（Controller / 快照服务共用，签名与返回结构零变化）
    // ==================================================================

    /** 数据库连接配置（只读，密码脱敏）—— 委派 {@link PurgeQuerySupport#loadDbConfig()} */
    public Map<String, Object> loadDbConfig() {
        return purgeQuerySupport.loadDbConfig();
    }

    /** 待清空表清单 —— 委派 {@link PurgeQuerySupport#describeTables()} */
    public List<Map<String, Object>> describeTables() {
        return purgeQuerySupport.describeTables();
    }

    /** 五类清除目标清单 —— 委派 {@link PurgeQuerySupport#describeTargets()} */
    public List<Map<String, Object>> describeTargets() {
        return purgeQuerySupport.describeTargets();
    }

    // ==================================================================
    // 四、内部实现
    // ==================================================================

    /**
     * 事务内逐表 DELETE —— 委派 {@link PurgeSqlExecutor#execute}。
     *
     * <p><b>为什么保留这个薄方法而不直接调静态工具</b>：{@code SqlTableWhitelistV1860Test}
     * 以「{@code new DataPurgeService()} + 反射注入 {@code jdbcTemplate} + 反射调
     * {@code purgeSelected}」的方式验证表名白名单闸门前置且不触碰数据库。
     * 保持声明位置与签名不变，该防退化门禁零改动继续生效；
     * {@code jdbcTemplate} 也因此必须留在本类（工具类无状态，由本方法传入）。
     */
    private Map<String, Integer> purgeSelected(List<String> tables, boolean zeroGoodsNumber) {
        return PurgeSqlExecutor.execute(jdbcTemplate, tables, zeroGoodsNumber);
    }
}
