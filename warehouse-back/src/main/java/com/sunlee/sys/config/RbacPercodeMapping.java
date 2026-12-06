package com.sunlee.sys.config;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 接口级鉴权 percode 映射表 —— <b>纯数据 + 纯函数，无 Spring / Servlet 依赖</b>。
 *
 * <p><b>为什么从 {@link SaTokenConfigure} 抽出（v1.8.60 / Nit-2）</b>：
 * 原类同时承担三件事：① 注册 Sa-Token 拦截器；② 维护公开/登录豁免/admin-only 三份路径清单
 * （{@code RbacCoverageRunner} 依赖它们做单一真源）；③ 维护「路径 → percode」的映射数据与推导算法。
 * 其中 ③ 是<b>纯映射</b>，既不读请求也不读会话，却占了原类一半篇幅，且每次新增写端点都要在
 * 同一文件里同时改「拦截器逻辑」与「权限码表」，评审时难以只关注映射本身。
 *
 * <p><b>抽出后的边界</b>：
 * <ul>
 *   <li>本类：实体白名单、前缀映射、规范名索引、特殊动作表、动作推导、percode 拼装 —— 只做字符串映射；</li>
 *   <li>{@link SaTokenConfigure}：拦截器注册、会话权限判定（{@code hasPermission}）、
 *       三份路径清单的单一真源、deny-by-default 开关 —— 只做运行时鉴权。</li>
 * </ul>
 *
 * <p><b>行为等价性</b>：{@link #derive(String, String)} 与拆分前
 * {@code SaTokenConfigure#deriveRequiredPercode} 逐行同构（同一份常量、同一判定顺序），
 * 由 {@code Nit2SplitV1860Test} 对全部既有断言样本逐条比对锁死。
 *
 * <p><b>红线</b>：新增写端点必须在本类 {@link #SPECIAL_ACTIONS} 显式声明，
 * 禁止依赖 {@link #deriveAction} 的通用 fallback；白名单变更必须同步
 * {@code sys_permission} 权限码与前端 {@code ROUTE_PERMISSION}。
 *
 * @Author: sunlee
 * @Date: 2026/12/04
 */
final class RbacPercodeMapping {

    private RbacPercodeMapping() {
        throw new AssertionError("工具类，禁止实例化");
    }

    /** 仅这些实体的接口受 RBAC 保护 */
    static final Set<String> PERMISSIONED_ENTITIES = Set.of(
            "dept", "menu", "permission", "role", "user",
            "customer", "provider", "goods", "notice", "loginfo",
            // 2026-10-14（v1.8.30）：cache 已整模块下线（前端 /system/cache 路由 +
            // CacheController + CachePool 的手动维护方法一并移除）。此处若仍保留 "cache"，
            // 会推导出 cache:syncCache / cache:removeAllCache 两个**库中已不存在的**权限码
            // （v1.8.29 已清 123/124）⇒ 鉴权结果被交给了"库里恰好没有这个码"这一偶然事实
            // （红线 49 的同型隐患）。端点既已不存在，就不该再有它的鉴权映射。
            // 2026-10-14（v1.8.29）：category 此前完全不在白名单 —— /category/** 五个接口
            // （含 addCategory/updateCategory/deleteCategory）对任意已登录用户放行。
            // 实测：qa_keeper1（rid=9，连 goods:view 都没有）调 updateCategory 返回"修改成功"。
            // 权限码 category:view/create/update/delete 由 mysql/update_v1829_category_rbac.sql 补齐，
            // 授权角色与 goods 完全对齐（rid 1/4/8/11），保证"能管商品的就能管分类"。
            "category",
            "inport", "outbound", "outport", "outboundReturn", "report",
            "requisition",
            // 2026-09-06: transfer/stocktaking 的 percode（transfer:view/execute/reject/create/delete、
            // stocktaking:view/adjust/create/delete/submit/update/void）在
            // mysql/update_transfer_stocktaking.sql 中已存在，但此前未纳入白名单 →
            // 这两个模块的接口（含 executeTransfer 真实移库、auditStocktaking 调账）
            // 对任意已登录用户完全放行。现纳入 RBAC，与前端 ROUTE_PERMISSION
            // （/business/transfer→transfer:view、/business/stocktaking→stocktaking:view）保持一致。
            "transfer", "stocktaking",
            // 2026-10-09（v1.8.6）: monthlyStocktake 已随「月度盘存」模块下线移除
            // （白名单项与 SPECIAL_ACTIONS 同步删除，菜单/权限行见 mysql/update_v186_remove_monthly_stocktake.sql）；
            // v1.7.0 曾一并纳入 stockBatch（批次台账），该模块已于 v1.8.0 随
            // FIFO 分批出库移除，白名单项与菜单权限同步下线（见 mysql/update_v176_remove_fifo.sql）。
            // 2026-10-08（v1.8.4）: inventorySnapshot 此前完全不在白名单 ——
            // 全项目检索 inventorySnapshot 在 PERMISSIONED_ENTITIES 中 0 处命中，
            // 于是 /inventorySnapshot/** 四个接口一律走 "未纳入白名单 → 默认放行" 分支
            // （只打一条 WARN），而其中 generateSnapshot 是**写库接口**。
            // 即：四类库存核对机制（盘点管理 / 月度盘存 / 库存快照 / 批次账）中，
            // 只有它对任意登录用户敞开。权限码 282~285 由 mysql/update_v184_batch.sql §6 补齐，
            // 与前端路由表 ROUTE_PERMISSION 的 /business/inventory-snapshot 对齐。
            "inventorySnapshot",
            "backup",      // 2026-08-07: backup:view/:restore 已存在 sys_permission，启用 RBAC
            // 2026-10-13（v1.8.23）: /sys/excel/export|import（Excel 数据备份/覆盖导入）
            // 挂在 /sys 前缀下，seg[1]="sys" 不在白名单 → 不登记就会整条 fail-open。
            // 两个方法名均无 CRUD 关键词，靠 ENTITY_BY_PREFIX + SPECIAL_ACTIONS
            // 分别映射到 excel:export / excel:import（见 buildSpecialActions）。
            "excel",
            // 2026-10-14（v1.8.24）: /sys/purge/config|plan|execute（页面内「清空数据」）
            // 同样挂在 /sys 前缀下，与 excel 同构处理。清空是**破坏性写库**操作，
            // 不登记就会整条 fail-open（任意登录用户可清空全库）。
            "purge",
            // 2026-12-06（v1.8.66 / H-02）: /sys/ledger/precheck（账本重建只读预检）。
            // 虽为只读端点，但仍按红线显式纳管 —— 它会暴露全库凭证规模、事件计数与
            // 逐商品/逐仓位差异，属高敏信息；且必须与导入同权（能导入的人才能预检）。
            "ledger");

    /**
     * 路径前缀 → entity 的强制映射（解决 seg[1] 取不到正确 entity 的情况，
     * 如 /sys/backup/list 前两段是 ["sys","backup"] 但 seg[1]="sys" 不在白名单）。
     */
    static final Map<String, String> ENTITY_BY_PREFIX = Map.of(
            "/sys/backup", "backup",
            // 2026-10-13（v1.8.23）：Excel 数据备份/导入同样挂在 /sys 下，
            // 与 backup 同构处理（seg[1]="sys" 推断不出实体）。
            "/sys/excel", "excel",
            // 2026-10-14（v1.8.24）：「清空数据」接口挂在 /sys/purge 下，与 excel 同构。
            "/sys/purge", "purge",
            // 2026-12-06（v1.8.66）：账本重建预检同样挂在 /sys 前缀下，与 excel/purge 同构。
            "/sys/ledger", "ledger",
            // 2026-09-12（v1.4.8）：操作日志接口挂在 /operationLog/**，seg[1]="operationlog"
            // 不在白名单 → 该路径整条 fail-open，任意登录用户可读取全系统审计日志；
            // 且前端 /system/operation-log 也漏配 ROUTE_PERMISSION，前后端同时敞开。
            // 修复方式：把它归入既有的 loginfo 实体，复用 /loginfo/** 相同的 info:* 权限码
            // （sys_permission id=73 info:view / 74 info:delete / 75 info:batchdelete），
            // 使「登录日志」与「操作日志」两个入口的可见范围保持一致。
            // 注意：percode 前缀是 info: 而非 loginfo: —— entity 名仅用于白名单集合匹配，
            // 前缀特化由 buildPercode 统一处理（两条分支共用同一出口，勿再各拼各的）。
            "/operationLog", "loginfo"
    );

    /**
     * entity 小写 → 白名单中规范写法的索引。
     *
     * <p><b>为什么必须有</b>：{@link #derive(String, String)} 用 {@code seg[1].toLowerCase()}
     * 规范化路径段，但 {@link #PERMISSIONED_ENTITIES} 里含有 camelCase 实体名
     * （{@code outboundReturn}）。两者直接 {@code contains} 判定恒为 false，
     * 于是 {@code /outboundReturn/**} 全部落到"未纳入白名单 → 默认放行"分支 ——
     * 退库（加库存）、撤销退库（扣库存）对任意登录用户完全敞开。
     *
     * <p>修复方式不是把白名单改成小写（那样 percode 会变成 {@code outboundreturn:view}，
     * 与库中既有的 {@code outboundReturn:view} 大小写不符，又会反向造成"功能不可用"），
     * 而是<b>大小写不敏感匹配、回填规范写法</b>：查表用小写键，拼 percode 用规范名。
     */
    static final Map<String, String> ENTITY_CANONICAL = buildCanonicalEntityIndex();

    private static Map<String, String> buildCanonicalEntityIndex() {
        Map<String, String> index = new HashMap<>(PERMISSIONED_ENTITIES.size() * 2);
        for (String entity : PERMISSIONED_ENTITIES) {
            index.put(entity.toLowerCase(), entity);
        }
        return index;
    }

    /**
     * 特殊业务动作 → percode action 的映射（按 entity 分组）。
     *
     * <p><b>为什么需要它</b>：{@link #deriveAction} 的通用关键词只能识别
     * save/add→create、update/edit→update、delete→delete 等 CRUD 动作，
     * 业务流程动作（提交/确认/审核/执行/驳回/作废/还原/导入）此前一律 fallback 成 {@code view}，
     * 由此产生两类真实缺陷：
     * <ol>
     *   <li><b>功能不可用</b>：{@code /requisition/addRequisition} 被推导为
     *       {@code requisition:create}，而库中实际权限码是 {@code requisition:apply}，
     *       导致领料员与库管员提交申请单均被拒（只剩超管的 {@code *:*} 能提交）；</li>
     *   <li><b>越权</b>：{@code /requisition/confirmRequisition}、{@code /stocktaking/auditStocktaking}
     *       被推导为 {@code <entity>:view}，持"查看"权限者即可确认出库扣库存、审核盘点调账；
     *       批量导入接口（{@code importGoods} 等）同理只需"查看"权限就能整批写库。</li>
     * </ol>
     *
     * <p><b>取值依据</b>：下表的 action 一律与 {@code sys_permission.percode} 中<b>既已存在或
     * 由本次迁移新增</b>的权限码对齐（见 {@code mysql/update_requisition.sql}、
     * {@code mysql/update_transfer_stocktaking.sql}、{@code mysql/update_v147_perms.sql}），
     * 不新增、不改写任何权限码，因此已按这些码授权的角色判定结果保持不变，
     * 仅"未授权动作的越权窗口"被关闭。
     *
     * <p><b>匹配顺序</b>：① 先按 entity 命中的关键词（子串匹配，<b>按本表声明顺序</b>取首个命中）；
     * ② 未命中再走通用 CRUD 推导；③ 仍未命中 fallback {@code view}。
     * 用 {@link LinkedHashMap} 而非 {@code Map.of}：后者迭代顺序未定义，
     * 一旦某实体的多个关键词互相包含（如 "confirm" 与 "confirmAll"），
     * 匹配结果会随 JVM 而变 —— 鉴权映射绝不能有这种不确定性。
     */
    static final Map<String, Map<String, String>> SPECIAL_ACTIONS = buildSpecialActions();

    private static Map<String, Map<String, String>> buildSpecialActions() {
        Map<String, Map<String, String>> map = new LinkedHashMap<>();

        // ═══════════════════════════════════════════════════════════════════════
        // 权限码表分区索引（v1.8.53 候选 / A-02：本次只补注释，不动任何映射）
        //   ① 业务单据与审核动作：requisition / transfer / stocktaking
        //   ② 快照留档与数据恢复：inventorySnapshot / backup
        //   ③ 数据交换与高危维护：excel / purge
        //   ④ 批量导入与撤销动作：goods / provider / inport / outbound / outboundReturn
        // 整表按「业务域 → 动作」顺序排列；新增写端点必须在本表显式声明，
        // 禁止依赖 deriveAction 的通用 fallback（红线：鉴权映射不许隐式依赖）。
        // ═══════════════════════════════════════════════════════════════════════

        // ── ① 业务单据与审核动作 ────────────────────────────────────────
        // 出库申请：库中无 requisition:create，提交对应 requisition:apply；确认/驳回为独立权限码
        map.put("requisition", ordered(
                "add", "apply",
                "confirm", "confirm",
                "reject", "reject"));

        // 调拨：审核执行/驳回为独立权限码（executeTransfer / rejectTransfer）
        map.put("transfer", ordered(
                "execute", "execute",
                "reject", "reject"));

        // 盘点：审核调账对应 stocktaking:adjust（库中无 stocktaking:audit）；提交/作废为独立权限码
        map.put("stocktaking", ordered(
                "audit", "adjust",
                "submit", "submit",
                "void", "void"));

        // 2026-10-09（v1.8.6）: 月度盘存已下线，原 monthlyStocktake 的 generate→create /
        // confirm→confirm / export→export 映射随模块删除（历史见 mysql/update_v161_monthly_stocktake.sql）。

        // ── ② 快照留档与数据恢复 ────────────────────────────────────────
        // 2026-10-08（v1.8.4）库存快照：与原月度盘存同构 —— generateSnapshot /
        // exportSnapshot 两个方法名里都没有通用 CRUD 关键词，若只把实体纳入白名单而不声明本表，
        // 它们会双双 fallback 成 inventorySnapshot:view。
        // 「生成快照」是写库动作，却只要"查看"权限就能调 → 等于换个方式继续 fail-open。
        // 因此必须声明：generate→create（权限码 283）、export→export（284），
        // loadAll / loadAllDates / loadMonths 走通用推导得到 view（285）。
        // v1.8.21：deleteSnapshot 虽含 "delete" 关键词可由通用推导命中 delete，
        // 但按红线「鉴权映射不许隐式依赖」，仍显式声明 delete→delete（权限码 286，
        // 默认仅授管理员角色）——删的是无法重算的历史月末留档，属高危写操作。
        // 见 mysql/update_v1821_month_end_snapshot.sql。
        map.put("inventorySnapshot", ordered(
                "generate", "create",
                "export", "export",
                "delete", "delete"));

        // 数据恢复：必须校验 backup:restore，否则持 backup:view 者即可还原/覆盖线上库。
        // 2026-10-14（v1.8.26）：新增「从快照恢复」三道闸门端点后，这里显式补上 snapshots→view。
        // 依据：deriveAction 的判定是"按声明顺序子串匹配"，snapshots 不含 restore，
        // 本来就会 fallback 成 backup:view —— 之所以仍然写出来，是因为
        // ① 红线「鉴权映射不许隐式依赖 fallback」：fallback 只是兜底，不是契约；
        // ② restore-plan / restore-execute 都含 "restore" 子串，命中的是本表第一条 restore 规则，
        //    与历史入口 restore 天然同权（backup:restore），无需新增权限码、无需 SQL 迁移。
        // 2026-10-14（v1.8.28）：新增「整理快照」删除端点 snapshot-delete，同样显式声明。
        // 它<b>不含</b> "restore" 子串，若漏声明，通用 CRUD 推导会给出 backup:delete ——
        // 库中并无此权限码，于是"对非超管恒 403、对超管靠 *:* 放行"，
        // 看起来"安全"，实则是把鉴权结果交给了"库里恰好没有这个码"这一偶然事实，
        // 一旦有人为了别的原因往 sys_permission 插了 backup:delete，删除接口就会对持码者敞开。
        // 显式映射到 backup:restore 的另一个理由是语义同级：删除快照与恢复快照同属
        // "管理可恢复点"的破坏性动作，且本操作不触碰数据库，风险不高于恢复。
        map.put("backup", ordered(
                "snapshots", "view",
                "snapshot-delete", "restore",
                "restore", "restore"));

        // ── ③ 数据交换与高危维护 ────────────────────────────────────────
        // 2026-10-13（v1.8.23）Excel 数据备份/导入：export/import/verify 均无 CRUD 关键词，
        // 不声明会双双 fallback 成 excel:view（库中无此码）→ 对非超管恒 403；
        // 且「导入」是覆盖写库的高危动作，绝不能与"查看"共用权限点。
        // 权限码 287/288/289 见 mysql/update_v1823_excel_backup_import.sql。
        // verify 是「再次输入登录密码」二次验证接口，单独成码以便审计。
        map.put("excel", ordered(
                "export", "export",
                "import", "import",
                "verify", "verify"));

        // 2026-10-14（v1.8.24）「清空数据」：config 无 CRUD 关键词（否则 fallback 成
        // purge:view，而库中只有 purge:view/purge:execute 两个码，需显式对齐）；
        // plan/execute 同样无关键词，且二者都是高危流程的组成部分，统一要求 purge:execute。
        // 权限码 290 purge:view / 291 purge:execute 见 mysql/update_v1824_data_purge_page.sql。
        map.put("purge", ordered(
                "config", "view",
                "plan", "execute",
                "execute", "execute"));

        // 2026-12-06（v1.8.66 / H-02）账本重建预检：precheck 无 CRUD 关键词，
        // 不声明就会 fallback 成 ledger:view —— 库中并无此码，结果是「对非超管恒 403、
        // 对超管靠 *:* 放行」，把鉴权结果交给「库里恰好没有这个码」这一偶然事实。
        // 显式映射到 ledger:precheck（权限码 296，见 mysql/update_v1866_ledger_rebuild.sql）。
        map.put("ledger", ordered("precheck", "precheck"));

        // ── ④ 批量导入与撤销动作 ────────────────────────────────────────
        // 2026-09-11 新增：批量导入
        // 导入接口路径（importGoods/importProvider/importInport/importOutbound）不含任何 CRUD 关键词，
        // 原先一律 fallback 成 <entity>:view —— "能看"即可整批写库。
        // 现要求各自独立的 <entity>:import 权限码（见 mysql/update_v147_perms.sql）。
        map.put("goods", ordered("import", "import"));
        map.put("provider", ordered("import", "import"));
        map.put("inport", ordered("import", "import"));
        map.put("outbound", ordered("import", "import"));

        // 2026-09-11 新增：撤销退库
        // /outboundReturn/cancelOutboundReturn 原先 fallback 成 outboundReturn:view，
        // 与"查看退库"共用同一权限点。但退库是加库存、撤销退库是扣库存，方向相反，
        // 共用一个权限点等于让"只读角色"获得扣库存能力 —— 现独立为 outboundReturn:cancel。
        // 注意 addOutboundReturn 含 "add"，由通用关键词正确推导为 outboundReturn:create，无需在此声明。
        map.put("outboundReturn", ordered("cancel", "cancel"));

        // ── ⑤ 报表导出（v1.8.57） ──────────────────────────────────────
        // 新增 /report/exportMonthlySummary、exportProviderPurchaseSummary、
        // exportDeptOutboundSummary、exportInventoryReport 四个只读端点。
        // 库中 sys_permission 仅有 report:view（无 report:export），导出与「查看报表」同权是符合
        // 现网授权的既定语义；这里仍按红线显式声明，禁止依赖 deriveAction 的通用 fallback：
        //   ① fallback 只是兜底不是契约，将来若有人往库里插入 report:export 会静默改变鉴权结果；
        //   ② 明确表达「导出不提升权限」，避免被误判为漏配而新增权限码 / SQL 迁移。
        map.put("report", ordered("export", "view"));

        return Collections.unmodifiableMap(map);
    }

    /**
     * 按「关键词1, 动作1, 关键词2, 动作2, ...」的顺序构造保序映射。
     *
     * @param kv 交替出现的关键词与动作名，长度必须为偶数
     * @return 保序且不可变的映射
     */
    private static Map<String, String> ordered(String... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("ordered() 需要成对的 keyword/action，实际长度=" + kv.length);
        }
        Map<String, String> m = new LinkedHashMap<>(Math.max(4, kv.length));
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    /**
     * 由请求路径推导所需 percode。格式：<entity>:<action>。
     * 1) 先按路径前缀查 {@link #ENTITY_BY_PREFIX}（处理 /sys/backup/list 这种前缀无法用 seg[1] 推断的场景）；
     * 2) 再按 seg[1] 推断；
     * 3) 仅对 {@link #PERMISSIONED_ENTITIES} 中的实体生效，其余返回 null（放行 + WARN 提示）。
     *
     * <p>本方法是 {@link SaTokenConfigure#deriveRequiredPercode(String, String)} 的唯一实现体；
     * 该实例方法保留在配置类上，是为了让 {@code RbacCoverageRunner} 与
     * {@code SaTokenConfigurePercodeTest} 的既有调用方式零改动。
     *
     * @param uri    请求路径（可带查询串，内部会截断）
     * @param method HTTP 方法
     * @return 所需 percode；实体未纳入 RBAC 时返回 null
     */
    static String derive(String uri, String method) {
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }
        // 1) 前缀优先。
        //    前缀比较同样大小写不敏感 —— seg[1] 分支用的是 toLowerCase()，
        //    两条分支若对大小写态度不一致，就会出现"同一控制器换个写法就绕过/失配"的空隙。
        //    前缀本身足够具体（/operationLog、/sys/backup），放宽大小写不会引入误判。
        String lowerUri = uri.toLowerCase();
        for (Map.Entry<String, String> e : ENTITY_BY_PREFIX.entrySet()) {
            if (lowerUri.startsWith(e.getKey().toLowerCase())) {
                String entity = e.getValue();
                if (!PERMISSIONED_ENTITIES.contains(entity)) {
                    return null;
                }
                return buildPercode(entity, uri, method);
            }
        }
        String[] seg = uri.split("/");
        if (seg.length < 2) {
            return null;
        }
        // 2) 默认 seg[1]：大小写不敏感查白名单，并回填白名单中的规范写法。
        //    规范写法用于拼 percode —— 必须与 sys_permission.percode 的大小写完全一致
        //    （如 outboundReturn:view），否则即使纳入白名单也会因大小写不符而恒判无权限。
        String entity = ENTITY_CANONICAL.get(seg[1].toLowerCase());
        if (entity == null) {
            return null;
        }
        return buildPercode(entity, uri, method);
    }

    /**
     * 由 entity 派生最终 percode —— <b>前缀分支与 seg[1] 分支的唯一出口</b>。
     *
     * <p><b>为什么必须收敛成一个出口</b>（2026-09-12 实测踩坑）：日志模块的 percode 前缀是
     * {@code info:}（库中为 {@code info:view/delete/batchdelete}），但 entity 名保留 {@code loginfo}
     * 用于白名单集合匹配，因此 {@link #derive(String, String)} 里需要一次"entity→前缀"的特化。
     * 该特化原先只写在 seg[1] 分支，{@code ENTITY_BY_PREFIX} 分支（{@code /operationLog/**}）
     * 直接拼 {@code entity + ":"} 绕过了它 → 推出库中不存在的 {@code loginfo:view} →
     * 即使把 operationLog 纳入白名单，接口仍会因"无此权限码"而对所有角色（含超管以外的管理员）恒判 403。
     * 收敛为单一出口后，两条分支的拼码规则不可能再分叉。
     *
     * @param entity 已确认在白名单中的规范实体名
     * @return 形如 {@code info:view} / {@code outboundReturn:cancel} 的 percode
     */
    private static String buildPercode(String entity, String uri, String method) {
        String prefix = "loginfo".equals(entity) ? "info" : entity;
        return prefix + ":" + deriveAction(uri, method, entity);
    }

    /**
     * 由请求路径推导动作名（percode 冒号后的部分）。
     *
     * <p>匹配顺序：① 按 entity 查 {@link #SPECIAL_ACTIONS} 的特殊业务动作（精确对齐库中已有权限码）；
     * ② 未命中再走通用 CRUD 关键词；③ 仍未命中 fallback {@code view}（只读接口的默认语义）。
     *
     * @param uri    去掉 contextPath 与查询串后的请求路径
     * @param method HTTP 方法（保留参数以便后续扩展，当前判定只依赖路径关键词）
     * @param entity 由路径推导出的实体名，用于查 {@link #SPECIAL_ACTIONS}
     * @return percode 的 action 部分
     */
    private static String deriveAction(String uri, String method, String entity) {
        String lower = uri.toLowerCase();
        // ① 特殊业务动作优先：保证与 sys_permission 中既有权限码一致
        Map<String, String> specials = SPECIAL_ACTIONS.get(entity);
        if (specials != null) {
            for (Map.Entry<String, String> e : specials.entrySet()) {
                if (lower.contains(e.getKey())) {
                    return e.getValue();
                }
            }
        }
        // ② 通用 CRUD 关键词
        if (lower.contains("selectrole")) {
            return "selectRole";
        }
        if (lower.contains("selectpermission")) {
            return "selectPermission";
        }
        if (lower.contains("resetpwd")) {
            return "resetPwd";
        }
        if (lower.contains("batchdelete")) {
            return "batchdelete";
        }
        if (lower.contains("delete")) {
            return "delete";
        }
        if (lower.contains("save") || lower.contains("add")) {
            return "create";
        }
        if (lower.contains("update") || lower.contains("edit")) {
            return "update";
        }
        // ③ 默认只读
        return "view";
    }
}
