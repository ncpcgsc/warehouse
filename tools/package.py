#!/usr/bin/env python3
"""安装包打包（v1.8.83-fix / R1-1 参数化收敛，版本唯一真源 = warehouse-back/pom.xml）。

★ 本文件由 package_v1883.py 参数化而来：1108 行累计闸门逐条保留，只把版本/路径字面量
  收敛为 tools/package_config.resolve() 的运行时推导；历史 10 份 package_v18xx.py
  已移入 archive/build-scripts/ 供追溯。今后升版只改 pom，不再派生新打包脚本。
★ 原始版本说明原样保留：

v1.8.83 独立安装包打包：版本升版发布（内容等价 v1.8.82：P2 依赖三项升版 + 迁移脚本版本清单与只读校验门禁）。

★ v1.8.83（版本升版发布；零代码/接口/SQL/RBAC/账本变更；存量库停服换 jar）：
  · 内容等价 v1.8.82：hutool 5.8.42 / druid 1.2.27 / mysql-connector-j 9.5.0，POI 5.4.1 不动；
    mysql/MIGRATION_MANIFEST.md + tools/verify_migrations.py 门禁延续有效。
  · 全量 mvn -o clean package 910/910；前端版本串 1.8.83 唯一注入。
  · connector 9.5.0 运行期专项观察通过（驱动协商/字符集/精度/认证/连接池全项无风险信号）。
★ 历史说明（v1.8.82 及更早，原样保留）：

★ v1.8.82（P2 依赖补齐 + 迁移脚本门禁；零接口/SQL/RBAC/账本变更；存量库停服换 jar）：
  · P2-5 依赖三项升版：hutool-all 5.8.25→5.8.42、druid-spring-boot-3-starter 1.2.20→1.2.27、
    mysql-connector-j 显式钉 9.5.0（原 BOM 管 9.4.0，防随 Spring Boot 升版静默漂移）；POI 5.4.1 不动。
  · P2-6 迁移脚本门禁：mysql/MIGRATION_MANIFEST.md（47 SQL 唯一登记表）+ tools/verify_migrations.py
    （R0–R5 只读校验、--self-test 真注入 6 坏样本）+ tools/verify-all.bat [1.5/3] 门禁。
  · 全量 mvn -o clean test 910/910；hutool 两版指纹一致、connector 9.5.0 认证链只读通过。
★ 本轮新增闸门（v1.8.82，源码级 + jar lib 级，独立于 verify）：
  · jar 内 BOOT-INF/lib 须含 hutool-all-5.8.42.jar / druid-spring-boot-3-starter-1.2.27.jar /
    mysql-connector-j-9.5.0.jar，且不得含 5.8.25 / 1.2.20 / 9.4.0；POI 仍 5.4.1（历史闸门保留）。
  · 包内须含 mysql/MIGRATION_MANIFEST.md 与 tools/verify_migrations.py；verify-all.bat 须含迁移门禁调用。

★ 历史说明（v1.8.81 及更早，原样保留）：

★ v1.8.79（安全修复；后端形参签名不变，前端请求凭据从 query 移到 form body；存量库停服换 jar）：
  · P0：backup.ts 三个恢复入口（restore-plan / restore-execute / restore）不再把登录密码、
    一次性确认码放 URL query，改走 POST 表单体（axios 拦截器自动转 form-urlencoded，
    Spring 同名 String 形参直接绑定，后端签名与 RBAC 均不变）。
  · P0 纵深防御：GlobalExceptionHandler.requestContext 对 query 中 password/pwd/code/token/
    secret/key 等敏感参数值脱敏为 ***；普通参数原样保留。
  · P1：poi-ooxml 5.2.5 → 5.4.1（CVE-2025-31672：重复 zip 条目可致 OOXML 内容掉包）；
    新增恶意夹具 duplicate_entry.xlsx + 判别测试（5.2.5 不抛异常、5.4.1 拒绝）。
  · 新增断言：后端日志脱敏 4 条 + POI 判别 2 条、前端恢复契约 4 条；
    mvn -o clean test 888/888、vue-tsc 零错、vitest 23/23。两项修复均做过拦截实验。
★ 本轮新增闸门（v1.8.79）：jar 内 GlobalExceptionHandler.class 常量池须含 sanitizeQuery；
  BOOT-INF/lib 须含 poi-ooxml-5.4.1.jar 且不得含 5.2.5；前端 backup.ts 源码（剥注释后）
  不得再出现 params: { password / params: { code；前端产物版本串须为 1.8.79。

★ 历史说明（v1.8.78 及更早，原样保留）：

★ v1.8.78（纯内部优化，输入输出与接口行为逐字不变；存量库停服换 jar）：
  · ① WebUtils.getHttpServletRequest() 与 getRequest() 实现完全重复 → 后者委托前者，
    两个 public static 签名保持不变，消除两处漂移风险。
  · ② CollectUtils.toNameMap 容量 Math.max(16, size()*2) 在超大集合（>2^30）时
    int 溢出为负，HashMap 构造器抛 IllegalArgumentException → 改 long 计算并夹到
    Integer.MAX_VALUE-8；常规输入返回值逐一相同。
  · ③ SnapshotRestoreService.dumpFailureReason() 原用 Files.readAllLines 把整个
    dump 失败日志载入内存（实际只需首条匹配行）→ 改 BufferedReader 逐行读、命中即返回。
  · 新增离线基线测试 OptimizeBaselineV1878Test（3 条：签名 + toNameMap 五边界 + 私有方法签名）；
    mvn -o clean test 882/882、vue-tsc 零错、vitest 19/19。
★ 本轮新增闸门（v1.8.78）：jar 内 WebUtils.class 常量池须同时含 getRequest 与
  getHttpServletRequest；CollectUtils.class 须含 Integer.MAX_VALUE 相关优化锚点；
  前端产物版本串须为 1.8.78（防止旧前端混入）。

★ 历史说明（v1.8.77 及更早，原样保留）：

★ v1.8.77（两项真实缺陷根治，零新增接口、零 RBAC 权限码新增、零现场 SQL 迁移；存量库停服换 jar）：
  · ★ 缺陷一（导入前置快照静默失败）：生产环境下 mariadb-dump 子进程 stdout/stderr
    继承句柄失效 → 首次写即失败（exit=5）→ 错误信息也写不进 stderr → 快照 0 字节 →
    导入/清空被硬中止。退出码矩阵实测：配置错=1、库不存在=2、写 stdout 失败=5。
    修复：新增 MysqlDumpRunner，主路径改用 --result-file（dump 自己写文件，绕过继承句柄），
    失败才回退原 stdout 重定向；成功判定加严为「exit=0 且产物非空」；失败输出完整诊断。
    ImportSnapshotSupport / SnapshotRestoreService 收敛到该执行器；
    MariadbDumpSupport.writeDefaultsFile 在 java.io.tmpdir 不可用时回退 backup 目录；
    start.bat 固定 -Djava.io.tmpdir=tmp 并创建该目录；backup.bat 修复 wmic 失效 +
    改用 --result-file + 空文件判定（三方 bat 已 GBK/CRLF 字节一致）。
  · ★ 缺陷二（期初报表归零）：Excel 覆盖导入走 ImportWriteSupport.writeInports 的 saveBatch，
    绕过 InportServiceImpl.saveInternal 的期初守卫 → 只落 month='期初' 不落 paytype →
    报表期初行 queryOpeningAmount 按 paytype='期初' 取数得到 0，期初金额被并入首个自然月。
    修复：writeInports 按已解析的 month 用 isOpeningMonth 判定，期初行落 PayTypeConst.OPENING；
    StockRecomputeService.verifyLedgerIdentity 新增事务内 fail-closed 同源校验，
    month/paytype 不同源即回滚，未来任何新写入路径漏落都会被闸门拦下。
  · 新增测试 5 条：ImportWriteSupportBehavior T-06/T-07（写入实体两侧判别）、
    OpeningConsistencyGateV1877 G-01/G-02（闸门判别力）、OpeningPaytypeDbV1877（真实 DB 落库）。
  · mvn clean test 879/879；vue-tsc 零错、vitest 19/19。
★ 本轮新增闸门（v1.8.77）：jar 内 ImportWriteSupport.class 须含 isOpeningMonth 与期初常量；
  StockRecomputeService.class 须含期初同源校验；MysqlDumpRunner.class 须含 result-file；
  前端产物版本串须为 1.8.77（防止旧前端混入）。

★ 历史说明（v1.8.76 及更早，原样保留）：

★ v1.8.76（第七轮：1 项真实缺陷修复 + 3 项去重治理，零接口新增、零现场 SQL 迁移、
  零 RBAC 权限码新增、零账本写入；存量库停服换 jar）：
  · ★ 真实缺陷（静默失败）：出库 Excel 导入「文件解析失败」路径先自建 code=Constast.ERROR，
    再交给 ExcelUtils.buildImportResult 拼装 —— 而该方法无条件 put("code", Constast.OK)，
    会把预设的 -1 覆盖为 200 并把 msg 改成「导入完成」。前端 request.ts 按 code===-1 判失败，
    收到 200 便走成功分支 → 用户看到「导入完成：成功 0 条，失败 0 条」，真实错误被静默吞掉。
    修复：出库端改走 ImportParseTemplate.buildErrorResult（与入库端同一出口）。
    影响面精确到一行：仅 OutboundController（入库端本就走 buildErrorResult，不受影响）。
  · 去重 ①：ExcelUtils.buildImportResult 由两份重载合并为单个泛型方法 <E>
    （字符串错误项与结构化 {row,msg} 错误项共用；字段顺序 success→fail→errors 逐字不变）。
  · 去重 ②：ProviderController / GoodsImportSupport 手搓的 {row,msg} 统一用 ExcelUtils.errorEntry；
    手搓的 {success,fail,errors} 统一用 ExcelUtils.buildImportResult。
  · 去重 ③：OutboundController 5 处手工拼装统一到 ImportParseTemplate.buildImportResult。
  · 新增防回归门禁 ImportResponseV1876Test（9 条）：期望值全为手写字面量；
    拦截实验（临时注入缺陷）确认 4 条断言立即失败（含 expected:<-1> but was:<200>），证明非恒真。
★ 本轮新增闸门（v1.8.76）：源码级 OutboundController 须引用 buildErrorResult、
  不得再出现 put("code" 自建错误码；ProviderController / GoodsImportSupport 不得再手搓
  {success,fail,errors} 与 {row,msg}；ExcelUtils.buildImportResult 实现数须恰为 1；
  jar 内 OutboundController.class 常量池须含 buildErrorResult。

★ v1.8.75（第六轮 P1×3 / P2×4 / P3×3 全量整改，零接口新增、零现场 SQL 迁移、
  零 RBAC 权限码新增、零账本写入；存量库停服换 jar）：
  · P1-1 自动化验证入口：tools/verify-all.bat 一键全量测试；tools/git-hooks/{pre-commit,pre-push}
    + tools/install-git-hooks.bat（钩子不受版本控制，每 clone 需执行一次）。
  · P1-2 前端测试与类型收敛：vitest 2.1.9 + @vue/test-utils + jsdom；request.spec.ts 19 用例；
    api 层 any 清零（新增 5 个 types 模块 + 12 组 Query/Payload 别名）。
  · P1-3 会话校验 fail-open 收敛：SessionRevocationSupport 连续失败计数（阈值 3），
    读请求保持放行、写请求（POST/PUT/DELETE）达阈值后 fail-closed 拒绝。
  · P2-1 响应形态 DTO 化：sys/common/{ValueResult<T>, ExistsResult, BatchSaveResult, UploadResult}
    替换 12 处固定字段端点的裸 Map<String,Object>，JSON 字段名与顺序逐字不变、前端零改动。
  · P2-2 跨文件重复去重（两轮）：IPermissionService#hasChildren 统一 4 处子节点判定；
    BatchRemarkSupport 抽取 2 处 rowRemark；ImportParseTemplate 委托 ExcelUtils 消除两套
    并行 buildImportResult；出库端复用入库端上限检查与回滚文案。
  · P2-3 ReportQuerySupport.monthlySummary 99 行拆为 3 个 private static，口径逐字不变。
  · P2-4 三处最大排序码查询下沉 Service（沿用 IDeptService#nextOrderNum 范式）。
  · P3 application.yml 231 -> 179 行；根目录 85 -> 45 项（archive/ 只移不删）；Goods.price 补口径 Javadoc。
★ 本轮新增闸门（v1.8.75）：源码级 IPermissionService 声明 hasChildren、两个 Controller 不得再含
  childQw、两个 ServiceImpl 不得再持私有 rowRemark、ImportParseTemplate 须委托 ExcelUtils；
  jar 内 BatchRemarkSupport / 四个 DTO class 必须存在，IPermissionService.class 常量池须含
  hasChildren，MenuController.class / PermissionController.class 常量池不得含 childQw（防回退），
  SessionRevocationSupport.class 须含 fail-closed 计数锚点。

本轮范围（v1.8.67 ~ v1.8.74，零接口新增、零现场 SQL 迁移、零 RBAC 权限码新增；存量库停服换 jar）：
  · v1.8.67（P0-1 + P2-1）：mysql/warehouse.sql 补 v1.8.66 账本对象（33 表 / 331 列 / 104 索引），
    init_migrations.sql 追加第 17 节，tools/schema_diff.py 入库。
  · v1.8.68（P0-2 + P1-5）：TransferServiceImpl#loadTransferItems 补部门范围校验（IDOR）。
  · v1.8.69（P1-3 + P1-4）：jar 内 password: ${DB_PASSWORD} 无默认值（fail-closed）；
    6 个交付脚本去硬编码口令（环境变量 -> db.password -> 报错）；公告 v-html -> 纯文本。
  · v1.8.70（P1-1）：Controller catch(Exception) 75 处 -> 12 处，异常统一交全局处理器。
  · v1.8.71（P1-2）：69 个写语义端点 @RequestMapping -> @PostMapping（URL 不变）。
  · v1.8.74（第四轮 P0-1 + P1-1/2/4/5）：删除商品不再信任客户端图片路径；图片重命名/删除下沉 Service 并事务提交后执行；
    登录/登出收紧为 POST；上传图片校验文件头并清理未引用临时文件；单据号跨重启续号、批次号加随机后缀。

★ 本轮新增闸门（v1.8.69 / P1-3）：包内 6 个脚本不得硬编码数据库口令、必须读取 db.password；
  包内**不得**包含 db.password 文件（口令不随交付物分发）；setup.bat 必须是交互询问版
  （首次安装无口令时不能被 fail-closed 卡死）。
★ 本轮新增闸门（v1.8.74）：包内 jar 必须含 UploadImageService / UploadTempFileCleaner；
  LoginController 必须含 @PostMapping 与 @GetMapping；GoodsController 删除接口不得再接收 goodsimg；
  BusNoGenerator 必须含 parseSequence / nextBatch，Mapper 恢复语句必须按 CHAR_LENGTH 排序。
★ 本轮保留闸门（v1.8.71 / P1-2）：包内 jar 的 TransferController 必须使用 @PostMapping。
★ 本轮保留闸门（v1.8.69 / P1-4）：包内前端产物不得含 v-html。
★ 本轮新增闸门（v1.8.66/67）：包内 mysql/init_migrations.sql 必须含第 17 节账本对象。

打包纪律（红线 40/55/57）：单遍 'w' 写完；产物已存在先清理或 --out 换路径；
版本字面量无 v 前缀、逐条 grep 锚点校验；种子危险语句与 dist-package md5 双闸门保留。
v1.8.62 闸门保留：包内 start.bat 必须为加固版（无 timeout /t、含 ping -n、含 OPS-02 探测段）。
v1.8.63 闸门保留：包内 jar 内的快照 mapper 必须是新价格口径（防旧 jar 混入）。
v1.8.65 闸门保留：包内 jar 必须含 logging.file.name、same-site: Lax、ForbiddenException.class，
且前端产物版本串必须为 1.8.77 —— 防止把旧 jar 打进安装包。
"""
import os
import sys
import zipfile

from package_config import resolve

CFG = resolve()
ROOT = CFG['root']
V = CFG['version']
FLAT = CFG['flat']
FIXED_JAR = CFG['jar']
OUT = CFG['zip']
# 可选：--out <path> 覆盖输出路径（默认仍落在仓库根目录）。
if '--out' in sys.argv:
    OUT = sys.argv[sys.argv.index('--out') + 1]
# 产物已存在（红线 57）：默认拒绝打包，提示先清理或换路径。
if os.path.exists(OUT):
    raise SystemExit(f'[ABORT] 产物已存在: {OUT}\n请先清理旧产物（红线 55/57），或用 --out 换新路径。')

ENTRIES = [
    'jre', 'mariadb', 'warehouse.jar', 'warehouse.sql', 'mysql',
    'setup.bat', 'start.bat', 'stop.bat', 'update.bat', 'backup.bat', 'backup-on-exit.bat',
    'install_backup_task.bat', 'build.bat', 'upload', '安装说明.md',
    # v1.8.60 / SEC-01：外部覆盖配置首次进入交付包。
    #   内容：关闭 Druid 监控页（stat-view-servlet.enabled=false）、关闭 MyBatis SQL 控制台日志
    #   （NoLoggingImpl）、Druid 初始连接 5。历史上该文件只存在于仓库，三个交付面都没有，
    #   导致现场/容器内 Druid 控制台以 admin/changeme 对局域网开放。
    #   start.bat 已 cd /d "%PROJECT_DIR%"，保证该文件被 Spring Boot 拾取。
    'application.yml',
]

EXCLUDE_DIR_NAMES = {'archive', 'target', '.idea', '.vscode', '__pycache__', 'node_modules', '.workbuddy',
                     'dist-package', 'jar-extract', 'warehouse-front'}
EXCLUDE_FILE_NAMES = {
    # 历史打包脚本（逐版本，含本轮）
    'package_v112.py', 'package_v113.py', 'package_v114.py', 'package_v115.py', 'package_v116.py',
    'package_v117.py', 'package_v118.py', 'package_v119.py', 'package_v120.py',
    'package_v130.py', 'package_v131.py', 'package_v132.py', 'package_v133.py', 'package_v134.py',
    'package_v135.py', 'package_v136.py', 'package_v137.py', 'package_v138.py', 'package_v139.py',
    'package_v140.py', 'package_v141.py', 'package_v142.py', 'package_v143.py', 'package_v144.py',
    'package_v145.py', 'package_v146.py', 'package_v147.py', 'package_v148.py', 'package_v149.py',
    'package_v150.py', 'package_v151.py', 'package_v152.py', 'package_v153.py',
    'package_v170.py', 'package_v175.py', 'package_v180.py', 'package_v181.py', 'package_v182.py',
    'package_v183.py', 'package_v184.py', 'package_v186.py', 'package_v187.py', 'package_v188.py',
    'package_v1811.py', 'package_v1812.py', 'package_v1813.py', 'package_v1814.py',
    'package_v1815.py', 'package_v1816.py', 'package_v1817.py', 'package_v1818.py',
    'package_v1819.py', 'package_v1820.py', 'package_v1821.py', 'package_v1822.py',
    'package_v1824.py', 'package_v1825.py', 'package_v1826.py', 'package_v1827.py',
    'package_v1828.py', 'package_v1829.py', 'package_v1830.py', 'package_v1833.py', 'package_v1834.py',
    'package_v1835.py', 'package_v1842.py', 'package_v1843.py', 'package_v1845.py', 'package_v1846.py',
    'package_v1847.py', 'package_v1848.py', 'package_v1849.py', 'package_v1850.py',
    'package_v1851.py', 'verify_zip_v1851.py', 'build_v1851.log', 'deploy_v1851.log',
    '_release_v1851', '_p0_v1851.log',
    # v1.8.53 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1853.py', 'verify_zip_v1853.py', 'run_v1853_verify.py',
    'probe_actuator_v1853.py', 'verify_zip_v1853_out.log',
    '_verify1853.log', '_verify1853_p0.log', '_probe_actuator.log',
    '_build1853.log', '_build1853b.log', '_build1853c.log', '_release_v1853',
    '_t1.log', '_t2.log', '_t3.log', '_c.log', '_tc.log', '_dl.log',
    'package_v1851.py', 'verify_zip_v1851.py',
    'package_v1832.py', 'package_v1831.py',
    'warehouse.sql.old_v1833_seed',
    'qa_v1822_p1_fixes.py', 'qa_v1822_intercept_p11.py', 'verify_zip_v1822.py',
    # v1.8.23 本轮 QA 脚本（留仓库追溯，不进交付包）
    'qa_v1823_excel_backup_import.py', 'verify_zip_v1823.py',
    # v1.8.24 本轮脚本（留仓库追溯，不进交付包）
    'qa_v1824_data_purge.py', 'keepalive_v1824.py',
    # v1.8.25 本轮脚本（留仓库追溯，不进交付包）
    'qa_v1825_import_error_clarity.py', 'diag_import_src.py', 'qa_v1825_out.log',
    'qa_p0_out.log', 'build_v1825.log', 'verify_zip_v1824.py', 'verify_zip_v1825.py',
    'verify_zip_v1825_out.log',
    # v1.8.26 本轮脚本（留仓库追溯，不进交付包）
    'qa_v1826_restore_from_snapshot.py', 'verify_zip_v1826.py', 'verify_zip_v1826_out.log',
    'qa_v1826_out.log', 'build_v1826.log', 'deploy_v1826.log', 'restore_fixture.sql',
    # v1.8.27 本轮脚本（留仓库追溯，不进交付包）
    'qa_v1827_date_index.py', 'qa_v1827_out.log', 'build_v1827.log', 'deploy_v1827.log',
    'verify_zip_v1827.py', 'verify_zip_v1827_out.log', 'e2e_v1827_date_index.cjs',
    'e2e_v1827_route_sweep.cjs', '_e2e_v1827.json', '_e2e_v1827_routes.json',
    '_route_sweep.log', 'qa_v1827_purge_out.log',
    '_probe6.cjs', '_probe_loginfo.cjs', 'qa_p0_out.log',
    'v1827-1-日期索引页.png', 'v1827-2-二级页-日期文件.png',
    # v1.8.28 本轮脚本与产物（留仓库追溯，不进交付包）
    'qa_v1828_snapshot_tidy.py', '_qa_v1828.json', '_qa_v1828_out.log',
    'e2e_v1828_snapshot_tidy.cjs', '_e2e_v1828.json',
    'verify_zip_v1828.py', 'verify_zip_v1828_out.log', 'build_v1828.log', 'deploy_v1828.log',
    '_regress_v1827.log', '_route_sweep_v1828.log', '_p0_v1828.log',
    'v1828-1-二级页整理操作条.png', 'v1828-2-删除确认弹窗.png',
    '_dumpv1828.err', '_dumpsafe.err',
    'archive_sql_backups.py',
    # v1.8.29 本轮脚本与产物（留仓库追溯，不进交付包）
    'verify_zip_v1829.py', 'verify_zip_v1829_out.log', 'build_v1829.log', 'deploy_v1829.log',
    '_p0_v1829.log', 'qa_v1829_out.log', 'build_v1829_pkg.log',
    # v1.8.30 本轮脚本与产物（留仓库追溯，不进交付包）
    'verify_zip_v1830.py', 'verify_zip_v1830_out.log', 'build_v1830.log', 'deploy_v1830.log',
    '_p0_v1830.log', 'build_v1830_pkg.log', 'qa_v1830_out.log',
    # v1.8.33 本轮脚本与产物（留仓库追溯，不进交付包）
    'verify_zip_v1833.py', 'verify_zip_v1834.py', 'qa_v1834_deploy.py', 'verify_zip_v1835.py', 'qa_v1835_deploy.py', 'verify_zip_v1833_out.log', 'build_v1833.log', 'deploy_v1833.log',
    '_p0_v1833.log', 'build_v1833_pkg.log', 'qa_v1833_out.log',
    # v1.8.32 本轮脚本与产物（留仓库追溯，不进交付包）
    'verify_zip_v1832.py', 'verify_zip_v1832_out.log', 'build_v1832.log', 'deploy_v1832.log',
    '_p0_v1832.log', 'build_v1832_pkg.log', 'qa_v1832_out.log',
    'verify_zip_v1831.py', 'verify_zip_v1831_out.log',
    'package_new.py', 'keepalive_v1821.py', 'qa_v1821_monthend_snapshot.py', 'verify_zip_v1821.py', 'e2e_v1821_monthend.js',
    'verify_zip_v181.py', 'verify_zip_v182.py', 'verify_zip_v183.py', 'verify_zip_v184.py',
    'verify_zip_v186.py', 'verify_zip_v187.py', 'verify_zip_v188.py', 'verify_zip_v189.py',
    'verify_zip_v1810.py', 'verify_zip_v1811.py', 'verify_zip_v1812.py', 'verify_zip_v1813.py',
    'verify_zip_v1814.py', 'verify_zip_v1815.py', 'verify_zip_v1816.py', 'verify_zip_v1817.py',
    'verify_zip_v1818.py', 'verify_zip_v1819.py', 'verify_zip_v1820.py',
    'run_v181_deploy.py', 'run_v181_keepalive.py', 'run_v182_verify.py', 'run_v183_verify.py',
    'run_v184_verify.py', 'run_v186_verify.py', 'run_v187_verify.py', 'run_v187_full.py',
    'run_v188_verify.py', 'run_v189_verify.py', 'run_v1810_verify.py', 'run_v1811_verify.py',
    'run_v1812_verify.py', 'run_v1813_verify.py', 'run_v1814_verify.py', 'run_v1815_verify.py',
    'run_v1816_verify.py', 'run_v1817_verify.py', 'run_v1818_verify.py', 'run_v1819_verify.py',
    'keepalive_v1812.py', 'keepalive_v1820.py', 'coldstart_measure.py', 'update_install_doc_v170.py',
    # v1.8.20 本轮 QA 脚本（留仓库追溯，不进交付包）
    'qa_v1820_masterdata.py', 'qa_v1820_flows.py', 'qa_v1820_reports.py',
    'qa_v1820_modules.py', 'qa_v1820_fix_verify.py', 'qa_v1820_p3_verify.py',
    '_tmp_unwind.py',
    # 开发期临时 jar / 日志
    'warehouse-new.jar', 'warehouse-new2.jar', 'warehouse-new3.jar', 'warehouse-new4.jar',
    'warehouse-v2.jar', 'warehouse-v3.jar', 'warehouse-debug.jar', 'warehouse-import.jar',
    'warehouse-optimized.jar',
    'nul', 'backend-app.log', 'backend-app.err', 'backend-app2.log', 'backend-app3.log',
    'mariadb.log', 'verify_log.txt', 'build_compile.log', 'build_v143.log',
    'mvn_v149_test.log', 'mvn_v149_package.log',
    'v152-app.log', 'v152-db.log', 'v152-migrate.log', 'v151-app.log', 'v151-db.log',
    'v151-migrate.log', 'v161-app.log', 'v161-db.log',
    # 验证/基准脚本与产物（开发过程，不进交付包）
    'full_test.py', 'bench_insert_v149.py', 'check_leftover_v149.py', 'extract_api_v149.py',
    'probe_v149.py', 'scan_v149.py', 'scan_n1_v149.py', 'perf_v149.py', 'test_v149_matrix.py',
    'run_v149_suite.py', 'verify_consistency_v149.py', 'verify_v151_fixes.py',
    'run_v151_suite.py', 'verify_v152_fixes.py', 'verify_v153_fixes.py', 'run_v152_suite.py',
    'verify_compare_2026.py', 'verify_monthly_compare.py', 'import_xlsx_2026.py',
    'extract_goods_location_2026.py', 'verify_goods_id_mapping.py',
    'verify_v182_monthly_inout.py', 'monthly_take_data_check.py',
    # v1.8.4 侦察/校验脚本
    'recon_v184.sql', 'schema_diff.py', 'fix_seed.py', 'check_seed_consistency.py',
    'd1_sql_dryrun.sh', 'seed_fixed.sql', 'seed_clean.sql',
    'api_v149.txt', 'scan_v149_report.txt', 'perf_baseline_v149.txt', 'perf_after_v149.txt',
    'perf_after_v149_run2.txt', 'bench_insert_v149.txt', 'probe_v149_report.txt',
    'test_v149_report.txt', 'warehouse_cj.txt',
    # 历史 QA 脚本
    'qa_r3_masterdata.py', 'qa_r3_flows.py', 'qa_r3_reports.py',
    'qa_r4_v186_redline.py', 'qa_r4_v186_inventory_snapshot.py', 'qa_r4_full_regression.py',
    'qa_p0_wms.py', 'qa_v189_inport_batch.py', 'qa_v1810_outbound_batch.py',
    # 现场数据导入产物（属客户业务数据，不进安装包）
    'import_report_2026.txt', 'compare_report_2026.txt', 'compare_monthly_2026.txt',
    'warehouse_import_2026.sql', 'warehouse.sql.seed-20260903.bak',
    'warehouse.sql.v153-decimal-bak.sql', 'warehouse.sql.pre-v184.bak',
    '出入库管理系统2026 .xlsx',
    '导入数据对比报告-2026.html', '数据导入报告-20261001.html',
    '数量小数化改造报告-v1.5.4.html', '数量小数化改造报告-v1.5.5.html',
    '数量小数化改造报告-v1.5.6.html', '金额精度调整报告-v1.5.7.html',
    '金额精度调整报告-v1.5.8.html', '金额精度调整报告-v1.6.0.html',
    '月度汇总台账口径改造报告-v1.5.9.html', '月度盘存功能交付报告-v1.6.1.html',
    'FIFO批次出库实施交付报告-v1.7.0.html', '出库FIFO批次拆分改造方案.html',
    '调拨与盘点管理设计指南.html', '项目功能图示-v1.4.9.html', '系统繁忙根因诊断报告-20260902.html',
    '功能交付报告-v1.1.7.html', '功能交付报告-v1.4.1.html',
    '代码优化建议报告.html', '代码安全审查报告.html', '代码安全审查报告-v1.3.4.html',
    '测试报告.html', '代码评审与优化及备份恢复说明.md',
    '库存账本核心链路深度审查报告-v1.8.30.html',
    # 历史 jar 备份
    'warehouse.jar.v1.5.0.bak', 'warehouse.jar.v1.5.1.bak', 'warehouse.jar.v1.5.2.bak',
    'warehouse.jar.v1.5.3.bak', 'warehouse.jar.v1.5.9.bak', 'warehouse.jar.v1.6.0.bak',
    'warehouse.jar.v1.6.1.bak', 'warehouse.jar.v132.bak', 'warehouse.jar.v133.bak',
    'warehouse.jar.v134.bak', 'warehouse.jar.v135.bak', 'warehouse.jar.v136.bak',
    'warehouse.jar.v147.bak', 'warehouse.jar.v148.bak', 'warehouse.jar.v181.bak',
    'warehouse.jar.v1.8.2.bak', 'warehouse.jar.v1.8.3.bak',
    'warehouse.jar.v1.8.4.bak', 'warehouse.jar.v1.8.5.bak', 'warehouse.jar.v1.8.6.bak',
    'warehouse_v184_pre_r3qa.jar', 'warehouse_v185_pre_v186.jar',
    '_backup_before_idx_fix',
    # 界面验证截图
    'verify_dashboard.png', 'verify_dept.png', 'verify_inport-analysis.png',
    'verify_inventory-report.png', 'verify_monthly-summary.png', 'verify_profit-analysis.png',
    'verify_purchase-summary.png', 'verify_stockout-summary.png', 'verify_unified-query.png',
    # 打包过程的探针文件
    'db_probe.txt', 'jar_list.txt', 'jar_md5.txt', 'launch.log', 'proc.txt',
    'probe1.txt', 'probe2.txt', 'dir_list.txt',
    'app-8081.log', 'backend-patched.log', 'mariadb-8081.log', 'mariadb.log',
    # v1.8.53 发布脚本与日志（留仓库追溯，不进交付包）
    '_v1853_release_verify.py', '_update_install_doc_v1853.py', '_verify1853.log',
    '_v1853_db.log', '_gen_release_v1853.py', 'v1.8.53发布报告.html',
    '_batch1853_qa.log',
    # v1.8.54 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1854.py', 'verify_zip_v1854.py', '_v1854_release_verify.py',
    '_update_install_doc_v1854.py', '_gen_release_v1854.py', '_build1854.log',
    '_verify1854.log', '_verify1854_zip.log', 'v1.8.54发布报告.html',
    # v1.8.55 脚本与产物（留仓库追溯，不进交付包）
    'package_v1855.py', 'verify_zip_v1855.py', '_v1855_release_verify.py',
    '_update_install_doc_v1855.py', '_gen_release_v1855.py', '_build1855.log',
    '_verify1855.log', '_verify1855_zip.log', 'v1.8.55发布报告.html',
    # v1.8.57 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1857.py', 'verify_zip_v1857.py', '_build1857.log',
    # v1.8.58 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1858.py', 'verify_zip_v1858.py', '_verify1858.py',
    '_gen_release_v1858.py', '_build1858.log', '_fe_build1858.log',
    '_verify1858.log', '_verify1858_full.log', '_verify1858_selftest.log',
    '_verify1858_zip.log', '_verify1858_zip_selftest.log', 'v1.8.58发布报告.html',
    # v1.8.60 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1860.py', 'verify_zip_v1860.py', '_verify1860.py',
    '_gen_release_v1860.py', '_build1860.log', '_fe_build1860.log',
    '_verify1860.log', '_verify1860_full.log', '_verify1860_selftest.log',
    '_verify1860_zip.log', '_verify1860_zip_selftest.log', 'v1.8.60发布报告.html',
    'warehouse-v1.8.59-install.zip',
    # v1.8.61 / v1.8.62 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1861.py', 'verify_zip_v1861.py', 'package_v1862.py', 'verify_zip_v1862.py',
    '_gen_release_v1862.py', '_verify1862.py', '_build1862.log', '_fe_build1862.log',
    '_verify1862.log', '_verify1862_full.log', '_verify1862_zip.log',
    'v1.8.61发布报告.html', 'v1.8.62发布报告.html',
    'warehouse-v1.8.60-install.zip', 'warehouse-v1.8.61-install.zip', 'warehouse-v1.8.62-install.zip',
    # v1.8.63 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1863.py', 'verify_zip_v1863.py', '_gen_release_v1863.py', '_verify1863.py',
    '_build1863.log', '_fe_build1863.log', '_verify1863.log', '_verify1863_full.log',
    '_verify1863_zip.log', 'v1.8.63发布报告.html', 'warehouse-v1.8.63-install.zip',
    # v1.8.65 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1865.py', 'verify_zip_v1865.py', 'v1.8.65发布报告.html',
    'warehouse-v1.8.65-install.zip',
    # v1.8.66 ~ v1.8.75 本轮脚本、报告与产物（留仓库追溯，不进交付包）
    'package_v1871.py', 'verify_zip_v1871.py', 'v1.8.71发布报告.html',
    'package_v1873.py', 'verify_zip_v1873.py', 'v1.8.74发布报告.html',
    'v1.8.73发布报告.html', 'warehouse-v1.8.73-install.zip',
    # v1.8.74 / v1.8.75 本轮脚本、报告与产物（留仓库追溯，不进交付包）
    'package_v1874.py', 'verify_zip_v1874.py', '_gen_package_v1874.py',
    '_intercept_v1874.py', '_intercept_v1874.log', 'v1.8.74发布报告.html',
    'warehouse-v1.8.74-install.zip',
    'package_v1875.py', 'verify_zip_v1875.py', '_gen_package_v1875.py',
    '_intercept_v1875.py', 'v1.8.75发布报告.html',
    'warehouse-v1.8.75-install.zip',
    # v1.8.76 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1877.py', 'verify_zip_v1877.py', 'v1.8.77发布报告.html',
    'warehouse-v1.8.77-install.zip',
    'package_v1878.py', 'verify_zip_v1878.py', 'v1.8.78发布报告.html',
    'warehouse-v1.8.78-install.zip',
    'package_v1879.py', 'verify_zip_v1879.py', 'v1.8.79发布报告.html',
    'warehouse-v1.8.79-install.zip',
    # v1.8.83 本轮脚本与产物（当前版，不进交付包）
    'package_v1883.py', 'verify_zip_v1883.py', '_gen_v1883_scripts.py',
    'v1.8.83发布报告.html', 'warehouse-v1.8.83-install.zip',
    '_fe_build1883.log', '_vitest1883.log', '_build1883.log',
    # v1.8.83-fix 补丁轮临时日志（版本串修复重建/重打包 + 拦截实验坏样本日志，不进交付包）
    '_fe_build1883_fix.log', '_build1883_fix.log', '_package1883_fix.log', '_pkg1883_bad.log',
    # v1.8.82 本轮脚本与产物（上一版，留仓库追溯，不进交付包）
    'package_v1882.py', 'verify_zip_v1882.py', '_gen_v1882_scripts.py',
    'v1.8.82发布报告.html', 'warehouse-v1.8.82-install.zip',
    '_fe_build1882.log', '_vitest1882.log', '_build1882.log',
    # v1.8.81 本轮脚本与产物（更早，留仓库追溯，不进交付包）
    'package_v1881.py', 'verify_zip_v1881.py',
    'package_v1876.py', 'verify_zip_v1876.py', 'v1.8.76发布报告.html',
    'warehouse-v1.8.76-install.zip',
    '代码审查_2026-12-07_第四轮.md', '_intercept_v1873.py', '_intercept_v1873.log',
    '代码审查_2026-12-06.md', '代码审查_2026-12-07.md',
    'dry_run_precheck_v1866.sql', 'dry_run_precheck_v1866.out.txt',
    'update_v1866_ledger_rebuild.sql',
    # v1.8.59 本轮脚本与产物（留仓库追溯，不进交付包）
    'package_v1859.py', 'verify_zip_v1859.py', '_verify1859.py',
    '_gen_release_v1859.py', '_build1859.log', '_fe_build1859.log',
    '_verify1859.log', '_verify1859_full.log', '_verify1859_selftest.log',
    '_verify1859_zip.log', '_verify1859_zip_selftest.log', 'v1.8.59发布报告.html',
    '_verify1857.log', '_verify1857_full.log', '_fe_build1857.log', 'v1.8.57发布报告.html',
    'package_v1856.py', 'verify_zip_v1856.py', '_build1856.log',
    '_verify1856.log', '_v1856_rollback.sql', '_v1856_opening_paytype_before.tsv',
    'v1.8.57发布报告.html',
    # 三专题候选脚本与报告（发布证据留仓库，不进交付包）
    '_v1853_residual_intercept.py', '_gen_residual_v1853.py', '_residual_full_test.log',
    '_residual_intercept_summary.log', '_c04_race_probe.py', '_c04_race_probe.log',
    '三专题残留修复验证报告-v1.8.53候选.html',
    # A-01 第二批候选脚本与报告（发布证据留仓库，不进交付包）
    '_a01_batch2_intercept.py', '_a01_batch2_onsite_check.py', '_gen_a01_batch2_report.py',
    '_a01_batch2_full_test.log', '_a01_batch2_full_test_after.log',
    '_a01_batch2_intercept_summary.log', '_a01_batch2_intercept_baseline.log',
    '_a01_batch2_intercept_after.log', '_a01_batch2_onsite_check.log',
    'A01第二批查询条件下沉验证报告-v1.8.53候选.html',
}

# v1.8.83-fix / R1-1：本版脚本、报告与产物自动排除；历史逐项登记保持不动（累计型）。
EXCLUDE_FILE_NAMES.update({
    f'package_v{FLAT}.py', f'verify_zip_v{FLAT}.py',
    f'v{V}发布报告.html', f'warehouse-v{V}-install.zip',
})


def should_skip(rel_path, parts):
    # mariadb/data 必须排除：确保 setup.bat 在新机器上初始化全新库，而不是带出旧数据
    if rel_path == 'mariadb/data' or rel_path.startswith('mariadb/data/'):
        return True
    for p in parts:
        if p in EXCLUDE_DIR_NAMES:
            return True
    if os.path.basename(rel_path) in EXCLUDE_FILE_NAMES:
        return True
    return False


if not os.path.exists(FIXED_JAR):
    raise SystemExit(f'[ERROR] {V} jar 不存在: {FIXED_JAR}')

# 打包前先对种子做「危险语句」硬校验（红线：DROP/CREATE DATABASE 会删库，宁可阻断打包）
SEED = os.path.join(ROOT, 'warehouse.sql')
with open(SEED, 'rb') as f:
    seed_txt = f.read().decode('utf-8', 'ignore')
for bad in ('DROP DATABASE', 'CREATE DATABASE', 'USE `warehouse`'):
    if bad in seed_txt:
        raise SystemExit(f'[ABORT] warehouse.sql 含危险语句「{bad}」—— 会强制切库/删库，拒绝打包')
first_line = seed_txt.splitlines()[0] if seed_txt.splitlines() else ''
if first_line.startswith('WARNING'):
    raise SystemExit('[ABORT] warehouse.sql 首行是客户端 WARNING 文本而非 SQL，拒绝打包')

# 校验 dist-package 关键文件已同步（防脚本误用旧 dist 打包）
DIST_JAR = os.path.join(ROOT, 'dist-package/warehouse.jar')
if os.path.exists(DIST_JAR):
    import hashlib
    src_md5 = hashlib.md5(open(FIXED_JAR, 'rb').read()).hexdigest()
    dist_md5 = hashlib.md5(open(DIST_JAR, 'rb').read()).hexdigest()
    if src_md5 != dist_md5:
        raise SystemExit(f'[ABORT] dist-package/warehouse.jar 与构建产物 md5 不一致\n'
                         f'  src:   {src_md5}\n'
                         f'  dist:  {dist_md5}\n'
                         f'请先执行：cp warehouse-back/target/warehouse-{V}.jar dist-package/warehouse.jar')

count = 0
# v1.8.60 修复：jre / mariadb 等大件物料实际存放在 dist-package/（仓库深度清理后已不在仓库根）。
# 旧逻辑只在 ROOT 下找，找不到就「静默 SKIP」→ 产出了不含 JRE/MariaDB 的残包（61 条目/55 MB，
# 无法独立安装）。现改为：ROOT 缺失时回退到 dist-package/，并在打包结束后做硬校验。
DIST_ROOT = os.path.join(ROOT, 'dist-package')
# 缺失即拒绝打包的关键物料（缺任何一个，安装包都不能独立安装）
REQUIRED_ENTRIES = ['jre', 'mariadb', 'warehouse.sql', 'setup.bat', 'start.bat', 'application.yml']
missing_required = []

with zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED) as zf:
    for entry in ENTRIES:
        if entry == 'warehouse.jar':
            zf.write(FIXED_JAR, 'warehouse.jar')
            count += 1
            print(f'+ file warehouse.jar ({V}, {os.path.getsize(FIXED_JAR)} bytes)')
            continue
        src = os.path.join(ROOT, entry)
        rel_root = ROOT
        if not os.path.exists(src):
            alt = os.path.join(DIST_ROOT, entry)
            if os.path.exists(alt):
                src = alt
                # rel 必须相对 dist-package 计算：EXCLUDE_DIR_NAMES 含 'dist-package'，
                # 若用 ROOT 为基准，rel_dp 会变成 'dist-package/jre/...' 被整目录跳过。
                rel_root = DIST_ROOT
                print(f'~ 来自 dist-package: {entry}')
            else:
                print(f'SKIP missing: {entry}')
                if entry in REQUIRED_ENTRIES:
                    missing_required.append(entry)
                continue
        if os.path.isfile(src):
            zf.write(src, entry)
            count += 1
            print(f'+ file {entry}')
            continue
        for dp, dn, fn in os.walk(src):
            rel_dp = os.path.relpath(dp, rel_root).replace(os.sep, '/')
            parts = rel_dp.split('/')
            if should_skip(rel_dp, parts):
                dn[:] = []
                continue
            for f in fn:
                full = os.path.join(dp, f)
                rel = rel_dp + '/' + f
                if should_skip(rel, parts + [f]):
                    continue
                zf.write(full, rel)
                count += 1
        if os.path.isdir(src):
            try:
                zf.getinfo(entry + '/')
            except KeyError:
                zi = zipfile.ZipInfo(entry + '/')
                zi.external_attr = 0o755 << 16
                zf.writestr(zi, '')
                count += 1
    # upload/.gitkeep：占位文件，保证空目录解压后仍存在（必须在同一 'w' 会话内写入）
    if 'upload/.gitkeep' not in zf.namelist():
        zi = zipfile.ZipInfo('upload/.gitkeep')
        zi.external_attr = 0o644 << 16
        zf.writestr(zi, '')
        count += 1


size_mb = os.path.getsize(OUT) / 1024 / 1024

# ---- 交付完整性硬闸门（v1.8.60 新增） ----
# 背景：本次首跑因 jre/mariadb 不在 ROOT 下被静默 SKIP，产出了 61 条目/55 MB 的残包，
#       该包无法独立安装却「看起来成功」。宁可阻断打包，也不产出不可用交付物。
problems = []

# ---- v1.8.74 新增：源码级防退化闸门（红线 91：物料缺失必须硬失败，禁静默 SKIP） ----
SRC_ROOT = os.path.join(ROOT, 'warehouse-back/src/main/java')

def _read_src(rel):
    p = os.path.join(SRC_ROOT, rel)
    if not os.path.isfile(p):
        problems.append('源码物料缺失: ' + rel)
        return ''
    return open(p, encoding='utf-8', errors='ignore').read()

_dump = _read_src('com/sunlee/sys/service/MariadbDumpSupport.java')
if _dump and '@Value("${spring.datasource.druid.password:' in _dump:
    problems.append('MariadbDumpSupport 仍存在 @Value 口令默认值（P0-1 fail-closed 回退）')
_utils = _read_src('com/sunlee/sys/common/WebUtils.java')
if _utils and 'isSuperAdmin' not in _utils:
    problems.append('WebUtils 缺少 isSuperAdmin 单一入口（P1-1 收敛回退）')
_purge = _read_src('com/sunlee/sys/service/PurgeQuerySupport.java')
if _purge and 'requireAllowedWhere' not in _purge:
    problems.append('PurgeQuerySupport 缺少 WHERE 白名单校验（P2-1 回退）')
_import = _read_src('com/sunlee/bus/service/impl/ExcelImportService.java')
if _import:
    if 'private int writeProviders(' in _import:
        problems.append('ExcelImportService 写入块回退（P1-2 拆分未生效）')
    if 'importWriteSupport.writeProviders(' not in _import:
        problems.append('ExcelImportService 未委托 ImportWriteSupport（P1-2 拆分未生效）')
    if 'stockRecomputeService.recomputeStock()' not in _import:
        problems.append('ExcelImportService 净额重算锚点丢失（红线）')

# ---- v1.8.75 新增：第六轮 P2-2 / P2-1 / P1-3 源码级防退化闸门 ----
# 剥注释前先屏蔽字符串字面量（红线 80）；探针须配反向断言（红线 89）。
def _gate_src(rel):
    """读源码并屏蔽字符串字面量 + 剥注释，避免注释/文案里的关键字造成误判。"""
    raw = _read_src(rel)
    if not raw:
        return ''
    import re as _re
    s = _re.sub(r'"(\\.|[^"\\])*"', '""', raw)
    s = _re.sub(r"'.'", "''", s)
    s = _re.sub(r'/\*.*?\*/', '', s, flags=_re.S)
    s = _re.sub(r'//[^\n]*', '', s)
    return s

# ---- v1.8.76 新增：出库导入错误码不被吞 + 导入响应单一出口（源码级防退化闸门）----
def _src_raw(rel):
    """只剥注释、保留字符串字面量 —— 用于查找 put("code") 这类「字面量反模式」。
    （_gate_src 会把字符串字面量屏蔽成 ""，无法用于字面量级反模式判定。）"""
    raw = _read_src(rel)
    if not raw:
        return ''
    import re as _re
    s = _re.sub(r'/\*.*?\*/', '', raw, flags=_re.S)
    s = _re.sub(r'//[^\n]*', '', s)
    return s

# ① 出库导入解析失败必须走标准错误出口，不得自建 code 后被 buildImportResult 覆盖
_ob = _gate_src('com/sunlee/bus/controller/OutboundController.java')
if _ob:
    if 'buildErrorResult' not in _ob:
        problems.append('OutboundController 未走 ImportParseTemplate.buildErrorResult（v1.8.76 错误码被吞回退）')
_ob_raw = _src_raw('com/sunlee/bus/controller/OutboundController.java')
if _ob_raw and 'put("code"' in _ob_raw:
    problems.append('OutboundController 仍自建 code 字段（会被 buildImportResult 覆盖，v1.8.76 缺陷回退）')
# ② 导入响应必须单一出口：商品 / 供应商端不得再手搓结构
for _rel in ('com/sunlee/bus/controller/ProviderController.java',
             'com/sunlee/bus/support/GoodsImportSupport.java'):
    _c = _gate_src(_rel)
    _c_raw = _src_raw(_rel)
    if _c and 'data.put("success"' in _c_raw:
        problems.append(_rel + ' 仍手搓 {success,fail,errors}（v1.8.76 去重回退）')
    if _c and 'put("row"' in _c_raw:
        problems.append(_rel + ' 仍手搓 {row,msg} 错误项（v1.8.76 去重回退）')
    if _c and 'ExcelUtils.buildImportResult' not in _c and 'errorEntry' not in _c:
        problems.append(_rel + ' 未复用 ExcelUtils 标准出口（v1.8.76 去重回退）')
# ③ ExcelUtils.buildImportResult 实现数须恰为 1（泛型合并）
_ex = _gate_src('com/sunlee/sys/common/ExcelUtils.java')
if _ex:
    _n_impl = _ex.count('buildImportResult(Map<String, Object> result')
    if _n_impl != 1:
        problems.append('ExcelUtils.buildImportResult 实现数=%d（应为 1，v1.8.76 泛型合并回退）' % _n_impl)

# P2-2：子节点判定必须下沉到 Service，两个 Controller 不得再自行查
_perm_iface = _gate_src('com/sunlee/sys/service/IPermissionService.java')
if _perm_iface and 'boolean hasChildren(Integer permissionId);' not in _perm_iface:
    problems.append('IPermissionService 未声明 hasChildren（P2-2 去重回退）')
for _rel in ('com/sunlee/sys/controller/MenuController.java',
             'com/sunlee/sys/controller/PermissionController.java'):
    _c = _gate_src(_rel)
    if _c:
        if 'childQw' in _c:
            problems.append(_rel + ' 仍含 childQw（P2-2 子节点判定未下沉）')
        if 'hasChildren(' not in _c:
            problems.append(_rel + ' 未委托 hasChildren（P2-2 去重回退）')
# P2-2：行级备注必须走 BatchRemarkSupport，两个 ServiceImpl 不得再持私有方法
for _rel in ('com/sunlee/bus/service/impl/InportServiceImpl.java',
             'com/sunlee/bus/service/impl/OutboundServiceImpl.java'):
    _c = _gate_src(_rel)
    if _c:
        if 'private String rowRemark(' in _c:
            problems.append(_rel + ' 仍持私有 rowRemark（P2-2 去重回退）')
        if 'BatchRemarkSupport.rowRemark(' not in _c:
            problems.append(_rel + ' 未委托 BatchRemarkSupport（P2-2 去重回退）')
# P2-2：两套并行 buildImportResult 必须合并
_tpl = _gate_src('com/sunlee/bus/support/ImportParseTemplate.java')
if _tpl:
    if 'ExcelUtils.buildImportResult(' not in _tpl:
        problems.append('ImportParseTemplate 未委托 ExcelUtils（P2-2 两套实现未合并）')
    if 'Constast.OK' in _tpl.split('buildImportResult(')[-1][:600]:
        problems.append('ImportParseTemplate.buildImportResult 仍自行拼 code（P2-2 未合并）')
# P1-3：会话校验写请求 fail-closed 锚点
_sr_src = _gate_src('com/sunlee/sys/service/SessionRevocationSupport.java')
if _sr_src:
    for _kw in ('consecutiveStatusFailures', 'FAIL_CLOSED_THRESHOLD', 'isWriteRequest'):
        if _kw not in _sr_src:
            problems.append('SessionRevocationSupport 缺少 ' + _kw + '（P1-3 fail-closed 回退）')

for _bat in ('package.bat', 'package-with-db.bat'):
    _bp = os.path.join(ROOT, _bat)
    if not os.path.isfile(_bp):
        problems.append('开发脚本缺失: ' + _bat)
    elif '123456' in open(_bp, 'rb').read().decode('gbk', 'ignore'):
        problems.append(_bat + ' 仍含硬编码口令（P0-2 回退）')
if missing_required:
    problems.append('关键物料缺失: ' + ', '.join(missing_required))

with zipfile.ZipFile(OUT) as zf:
    names = zf.namelist()
    for must in ('jre/bin/java.exe', 'mariadb/bin/mariadbd.exe', 'warehouse.jar',
                 'warehouse.sql', 'application.yml'):
        if must not in names:
            problems.append(f'包内缺少 {must}')
    # mariadb/data 必须被排除（setup.bat 需初始化全新库）
    if any(n.startswith('mariadb/data/') for n in names):
        problems.append('包内含 mariadb/data —— 会带出旧库，违反「setup.bat 初始化新库」约定')
    # v1.8.62 新增：包内 start.bat 必须是加固版
    try:
        sb = zf.read('start.bat')
    except KeyError:
        problems.append('包内缺少 start.bat')
        sb = b''
    if sb:
        # 红线 89 探针自指：注释里会引用被禁用的写法（OPS-02 注释含 "start http://..."），
        # 全文子串匹配会命中注释本身。故先剥离 rem / :: 注释行，只对可执行语句判定。
        def _code(b):
            out = []
            for line in b.split(b'\r\n'):
                s = line.strip()
                if not s:
                    continue
                low = s.lower()
                if low.startswith(b'rem ') or low == b'rem' or low.startswith(b'::'):
                    continue
                out.append(s)
            return b'\r\n'.join(out)
        sb_code = _code(sb)
        if b'timeout /t' in sb_code:
            problems.append('包内 start.bat 可执行语句仍含 timeout /t —— 不是 v1.8.62 加固版（疑取到 dist-package 旧回退源）')
        if b'ping -n' not in sb_code:
            problems.append('包内 start.bat 可执行语句缺少 ping -n 等待语句')
        if b'OPS-02' not in sb:
            problems.append('包内 start.bat 缺少 OPS-02 显式浏览器探测段')
        # v1.8.65 / OBS-01b: javaw stdout/stderr must land on disk (strip comments first)
        if b'> logs\\console.log 2>&1"' not in sb_code:
            problems.append('包内 start.bat 未把 javaw 输出重定向到 logs\\console.log（OBS-01b 未生效）')
        if b'%COMSPEC% /c "jre\\bin\\javaw.exe' not in sb_code:
            problems.append('包内 start.bat 未用 cmd /c + 相对路径拉起 javaw（OBS-01b 未生效）')
        if b'if not exist "logs" mkdir "logs"' not in sb_code:
            problems.append('包内 start.bat 启动前未创建 logs 目录（OBS-01b 未生效）')
        import re as _re
        if _re.search(rb'(?im)^\s*start\s+http', sb_code):
            problems.append('包内 start.bat 可执行语句仍含 start http —— OPS-02 未生效')
        try:
            sb.decode('gbk')
        except UnicodeDecodeError:
            problems.append('包内 start.bat 不是 GBK 编码 —— 中文 Windows 下会乱码')
        if b'\r\n' not in sb or sb.count(b'\n') != sb.count(b'\r\n'):
            problems.append('包内 start.bat 换行符不是纯 CRLF')
    # 包内 jar 必须与构建产物 md5 一致
    import hashlib as _h
    if _h.md5(zf.read('warehouse.jar')).hexdigest() != _h.md5(open(FIXED_JAR, 'rb').read()).hexdigest():
        problems.append('包内 warehouse.jar 与构建产物 md5 不一致')

    # v1.8.63 新增：包内 jar 内的快照 mapper 必须是新价格口径（防旧 jar / 旧 mapper 混入）
    import io as _io
    import re as _re2
    with zipfile.ZipFile(_io.BytesIO(zf.read('warehouse.jar'))) as jz:
        mpath = 'BOOT-INF/classes/mapper/bus/InventorySnapshotMapper.xml'
        if mpath not in jz.namelist():
            problems.append(f'包内 jar 缺少 {mpath}')
        else:
            xml = jz.read(mpath).decode('utf-8', 'ignore')
            # 红线 80/89：先剥 XML 注释再判定，否则说明文字里的旧写法会误报
            code = _re2.sub(r'(?s)<!--.*?-->', ' ', xml)
            if 'COALESCE(pa.avgPrice, g.price, 0)' not in code:
                problems.append('包内快照 mapper 未使用加权平均入库价口径（PRICE-02 未生效）')
            if 'IFNULL(g.price, 0)' in code:
                problems.append('包内快照 mapper 仍含旧档案价写法 IFNULL(g.price, 0) —— 现场金额会恒为 0')
            if 't.stockQuantity * t.price' not in code:
                problems.append('包内快照 mapper 金额未由外层「数量 × 单价」计算')

        # v1.8.65 新增：OBS-01 / ERR-02 / SEC-02 三处闸门
        yml_path = 'BOOT-INF/classes/application.yml'
        if yml_path not in jz.namelist():
            problems.append(f'包内 jar 缺少 {yml_path}')
        else:
            yml = jz.read(yml_path).decode('utf-8', 'ignore')
            if 'logging.file.name' not in yml or './logs/warehouse.log' not in yml:
                problems.append('包内 jar 未配置日志落盘（OBS-01 未生效）')
            if 'same-site: Lax' not in yml:
                problems.append('包内 jar 未显式声明 Cookie SameSite（SEC-02 未生效）')
            # v1.8.69 / P1-3：口令 fail-closed。先剥注释再判定（红线 80/89：
            #   注释里会引用历史写法「原为 ${DB_PASSWORD:123456}」「admin/changeme」）。
            yml_code = '\n'.join(
                (l.split(' #')[0] if not l.strip().startswith('#') else '')
                for l in yml.splitlines())
            if 'password: ${DB_PASSWORD}' not in yml_code:
                problems.append('包内 jar 未使用 password: ${DB_PASSWORD}（P1-3 fail-closed 未生效）')
            if '123456' in yml_code or 'changeme' in yml_code:
                problems.append('包内 jar 仍含弱默认口令字面量（P1-3 未生效）')
            if 'login-password: ${DRUID_PASSWORD:}' not in yml_code:
                problems.append('包内 jar 的 Druid 控制台凭据未清空（P1-3 未生效）')
        # v1.8.75 / P1-2：写端点必须收紧为 @PostMapping（class 常量池含注解名）
        tc = 'BOOT-INF/classes/com/sunlee/bus/controller/TransferController.class'
        if tc not in jz.namelist():
            problems.append(f'包内 jar 缺少 {tc}')
        elif b'PostMapping' not in jz.read(tc):
            problems.append('包内 jar 的 TransferController 未使用 @PostMapping（P1-2 未生效）')
        # v1.8.75：第四轮修复闸门（class 常量池含方法/注解名）
        for _cls in ('com/sunlee/sys/service/UploadImageService',
                     'com/sunlee/sys/config/UploadTempFileCleaner'):
            _p = 'BOOT-INF/classes/' + _cls + '.class'
            if _p not in jz.namelist():
                problems.append(f'包内 jar 缺少 {_p}（v1.8.74 未生效）')
        lc = 'BOOT-INF/classes/com/sunlee/sys/controller/LoginController.class'
        if lc not in jz.namelist():
            problems.append(f'包内 jar 缺少 {lc}')
        else:
            _lc = jz.read(lc)
            for _kw in (b'PostMapping', b'GetMapping', b'login', b'logout', b'currentUser'):
                if _kw not in _lc:
                    problems.append(f'LoginController 缺少 {_kw.decode()}（v1.8.75 HTTP 方法收紧未生效）')
        gc = 'BOOT-INF/classes/com/sunlee/bus/controller/GoodsController.class'
        if gc not in jz.namelist():
            problems.append(f'包内 jar 缺少 {gc}')
        elif b'deleteGoods' not in jz.read(gc):
            problems.append('GoodsController 缺少 deleteGoods（v1.8.74 未生效）')
        bg = 'BOOT-INF/classes/com/sunlee/bus/support/BusNoGenerator.class'
        if bg not in jz.namelist():
            problems.append(f'包内 jar 缺少 {bg}')
        else:
            _bg = jz.read(bg)
            for _kw in (b'parseSequence', b'nextBatch'):
                if _kw not in _bg:
                    problems.append(f'BusNoGenerator 缺少 {_kw.decode()}（v1.8.74 单据号修复未生效）')
        # v1.8.73 本轮新增：P1-3 会话撤销 + P2-2 盘点聚合 / 缓存去重
        _sr = 'BOOT-INF/classes/com/sunlee/sys/service/SessionRevocationSupport.class'
        if _sr not in jz.namelist():
            problems.append('包内 jar 缺少 SessionRevocationSupport（P1-3 未生效）')
        else:
            for _kw in (b'assertActive', b'kickout', b'revokeByRole'):
                if _kw not in jz.read(_sr):
                    problems.append(f'SessionRevocationSupport 缺少 {_kw.decode()}（P1-3 未生效）')
        _st = 'BOOT-INF/classes/com/sunlee/bus/service/impl/StocktakingServiceImpl.class'
        if _st not in jz.namelist() or b'diffByGoods' not in jz.read(_st):
            problems.append('StocktakingServiceImpl 缺少盘点聚合（P2-2 未生效）')
        _ctx = 'BOOT-INF/classes/com/sunlee/sys/cache/CacheTxSupport.class'
        if _ctx not in jz.namelist() or b'TX_EVICT_KEYS' not in jz.read(_ctx):
            problems.append('CacheTxSupport 缺少事务内失效去重（P2-2 未生效）')

        # ---- v1.8.74 / P1-2 + 第五轮整改：jar 内 class 常量池防退化 ----
        for _sp, _kw in (
                ('com/sunlee/bus/support/ImportWriteSupport', b'writeProviders'),
                ('com/sunlee/bus/support/ImportSnapshotSupport', b'snapshotCurrentDb'),
                ('com/sunlee/sys/common/WebUtils', b'isSuperAdmin'),
                ('com/sunlee/sys/service/PurgeQuerySupport', b'isAllowedWhere'),
                ('com/sunlee/bus/service/impl/ExcelImportService', b'importWriteSupport'),
        ):
            _cp = 'BOOT-INF/classes/' + _sp + '.class'
            if _cp not in jz.namelist():
                problems.append('包内 jar 缺少 ' + _sp + '（v1.8.74 未生效）')
            elif _kw not in jz.read(_cp):
                problems.append(_sp + ' 缺少 ' + _kw.decode() + '（v1.8.74 未生效）')
        _mds = 'BOOT-INF/classes/com/sunlee/sys/service/MariadbDumpSupport.class'
        if _mds in jz.namelist() and b'123456' in jz.read(_mds):
            problems.append('MariadbDumpSupport.class 常量池仍含弱默认口令（P0-1 未生效）')
        # v1.8.69 / P1-4：前端产物不得再出现 v-html
        for _n in jz.namelist():
            if _n.startswith('BOOT-INF/classes/static/assets/') and _n.endswith('.js'):
                if b'v-html' in jz.read(_n):
                    problems.append(f'包内前端产物 {_n} 仍含 v-html（P1-4 未生效）')
                    break
        if 'BOOT-INF/classes/com/sunlee/sys/exception/ForbiddenException.class' not in jz.namelist():
            problems.append('包内 jar 缺少 ForbiddenException.class（ERR-02 未生效）')
        cors_cls = 'BOOT-INF/classes/com/sunlee/sys/config/CorsConfig.class'
        if cors_cls not in jz.namelist():
            problems.append(f'包内 jar 缺少 {cors_cls}')
        elif b'app.cors.enabled' not in jz.read(cors_cls):
            problems.append('包内 CorsConfig 无 app.cors.enabled 开关（SEC-02 未生效）')
        # 前端版本串必须随 pom 升到 1.8.83
        hit_1877 = False
        for n in jz.namelist():
            if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js'):
                if V.encode() in jz.read(n):
                    hit_1877 = True
                    break
        if not hit_1877:
            problems.append(f'包内 jar 的前端产物未注入版本号 {V}')

        # ---- v1.8.83-fix：版本串必须出现在入口页，而不只在懒加载 chunk ----
        # 背景：版本串此前只被侧栏（布局组件）引用 → 被 Vite 拆成懒加载 chunk，
        # 入口 index.html 对版本不可见，现场确认部署版本必须先知道带 hash 的 chunk 文件名。
        _entry_html_name = 'BOOT-INF/classes/static/index.html'
        if _entry_html_name not in jz.namelist():
            problems.append('包内 jar 缺少 static/index.html（前端入口页缺失）')
        else:
            _entry_html = jz.read(_entry_html_name).decode('utf-8', 'ignore')
            if 'name="app-version"' not in _entry_html:
                problems.append('包内 jar 的入口页缺少 name="app-version" meta（版本串无法一条 curl 确认）')
            if f'content="{V}"' not in _entry_html:
                problems.append(f'包内 jar 的入口页版本串不是 {V}')
            if '%APP_VERSION%' in _entry_html:
                problems.append('包内 jar 的入口页仍残留 %APP_VERSION% 占位符（构建期注入未生效）')

        # ---- v1.8.76：jar 内 OutboundController 须引用标准错误出口（错误码不被吞）----
        _cp76 = 'BOOT-INF/classes/com/sunlee/bus/controller/OutboundController.class'
        if _cp76 in jz.namelist():
            if b'buildErrorResult' not in jz.read(_cp76):
                problems.append('包内 jar 的 OutboundController.class 未引用 buildErrorResult（v1.8.76 缺陷回退）')
        _cp76b = 'BOOT-INF/classes/com/sunlee/sys/common/ExcelUtils.class'
        if _cp76b in jz.namelist():
            if b'buildImportResult' not in jz.read(_cp76b):
                problems.append('包内 jar 的 ExcelUtils.class 缺少 buildImportResult（v1.8.76 去重回退）')
        # ---- v1.8.77：快照闸门 + 期初 paytype 根治（class 常量池，注释不参与）----
        _cp77w = 'BOOT-INF/classes/com/sunlee/bus/support/ImportWriteSupport.class'
        if _cp77w in jz.namelist():
            _w = jz.read(_cp77w)
            if b'isOpeningMonth' not in _w:
                problems.append('ImportWriteSupport.class 缺少 isOpeningMonth（v1.8.77 期初 paytype 根治回退）')
            if '期初'.encode('utf-8') not in _w:
                problems.append('ImportWriteSupport.class 缺少期初常量（v1.8.77 根治未生效）')
        else:
            problems.append('包内 jar 缺少 ImportWriteSupport.class（v1.8.77 根治未生效）')
        _cp77s = 'BOOT-INF/classes/com/sunlee/bus/service/impl/StockRecomputeService.class'
        if _cp77s in jz.namelist() and '期初'.encode('utf-8') not in jz.read(_cp77s):
            problems.append('StockRecomputeService.class 缺少期初同源校验（v1.8.77 fail-closed 回退）')
        _cp77d = 'BOOT-INF/classes/com/sunlee/sys/service/MysqlDumpRunner.class'
        if _cp77d in jz.namelist():
            if b'result-file' not in jz.read(_cp77d):
                problems.append('MysqlDumpRunner.class 缺少 result-file（v1.8.77 快照闸门回退）')
        else:
            problems.append('包内 jar 缺少 MysqlDumpRunner.class（v1.8.77 快照闸门未生效）')
        # ---- v1.8.78：三项纯内部优化（class 常量池，注释不参与）----
        # ① WebUtils 两方法必须都还在（去重后 getHttpServletRequest 委托 getRequest）
        _cp78w = 'BOOT-INF/classes/com/sunlee/sys/common/WebUtils.class'
        if _cp78w in jz.namelist():
            _w78 = jz.read(_cp78w)
            for _kw in (b'getRequest', b'getHttpServletRequest'):
                if _kw not in _w78:
                    problems.append('WebUtils.class 缺少 ' + _kw.decode() + '（v1.8.78 去重回退）')
        else:
            problems.append('包内 jar 缺少 WebUtils.class（v1.8.78 未生效）')
        # ② CollectUtils 容量溢出保护：源码级锚点（常量池无字面量，改查源码）
        _cu_src = _read_src('com/sunlee/sys/common/CollectUtils.java')
        if _cu_src:
            _cu_code = _gate_src('com/sunlee/sys/common/CollectUtils.java')
            if 'Integer.MAX_VALUE - 8' not in _cu_code:
                problems.append('CollectUtils 缺少容量溢出保护（v1.8.78 回退）')
        # ③ SnapshotRestoreService 逐行读：源码级锚点
        _ss_src = _gate_src('com/sunlee/sys/service/SnapshotRestoreService.java')
        if _ss_src:
            if 'readAllLines' in _ss_src:
                problems.append('SnapshotRestoreService 仍用 readAllLines 全量读（v1.8.78 回退）')
            if 'BufferedReader' not in _ss_src:
                problems.append('SnapshotRestoreService 缺少 BufferedReader 逐行读（v1.8.78 回退）')
        # ---- v1.8.79：P0 日志脱敏 + P1 POI 5.4.1（class 常量池 / lib / 前端源码）----
        _cp79g = 'BOOT-INF/classes/com/sunlee/sys/handler/GlobalExceptionHandler.class'
        if _cp79g in jz.namelist():
            if b'sanitizeQuery' not in jz.read(_cp79g):
                problems.append('GlobalExceptionHandler.class 缺少 sanitizeQuery（v1.8.79 日志脱敏回退）')
        else:
            problems.append('包内 jar 缺少 GlobalExceptionHandler.class（v1.8.79 未生效）')
        _libs79 = jz.namelist()
        if 'BOOT-INF/lib/poi-ooxml-5.4.1.jar' not in _libs79:
            problems.append('包内 jar 缺少 poi-ooxml-5.4.1.jar（CVE-2025-31672 修复回退）')
        if 'BOOT-INF/lib/poi-ooxml-5.2.5.jar' in _libs79:
            problems.append('包内 jar 仍含 poi-ooxml-5.2.5.jar（CVE-2025-31672 未修复）')
        _fe79 = os.path.join(ROOT, 'warehouse-front/src/api/backup.ts')
        if os.path.isfile(_fe79):
            _b79 = open(_fe79, encoding='utf-8', errors='ignore').read()
            _b79code = '\n'.join(l.split('//')[0] for l in _b79.splitlines())  # 剥注释防自指（红线 80/89）
            for _bad in ('params: { password', 'params: { code', 'params: { file, ackRisk }'):
                if _bad in _b79code:
                    problems.append('backup.ts 仍有凭据走 query: ' + _bad + '（v1.8.79 P0 回退）')
        else:
            problems.append('找不到前端 backup.ts（v1.8.79 P0 闸门无法校验）')
        # ---- v1.8.80：O1-O4 四项零行为变化内部优化（class 常量池 + 源码级）----
        # ① O1：GoodsServiceImpl.loadAllWarning 直接 return（去中间变量）
        _cp80g = 'BOOT-INF/classes/com/sunlee/bus/service/impl/GoodsServiceImpl.class'
        if _cp80g not in jz.namelist():
            problems.append('包内 jar 缺少 GoodsServiceImpl.class（O1 回退）')
        _g80_src = _gate_src('com/sunlee/bus/service/impl/GoodsServiceImpl.java')
        if _g80_src:
            if 'return baseMapper.loadAllWarning();' not in _g80_src:
                problems.append('loadAllWarning 未直接 return（O1 去冗余回退）')
        # ② O2：BusinessCacheAspect.log 必须是 static final
        _bca_src = _gate_src('com/sunlee/bus/cache/BusinessCacheAspect.java')
        if _bca_src:
            if 'private static final Log log' not in _bca_src:
                problems.append('BusinessCacheAspect.log 非 static final（O2 回退）')
        # ③ O3：validateDateRange 只解析一次（parsed 数组复用），错误文案不变
        _rb_src = _gate_src('com/sunlee/bus/support/ReportBuildSupport.java')
        if _rb_src:
            _vdr = _rb_src.split('validateDateRange(')[-1][:700] if 'validateDateRange(' in _rb_src else ''
            # 取方法体：以 public static String validateDateRange 定位
            _vdr2 = _rb_src.split('public static String validateDateRange')[1][:1200] if 'public static String validateDateRange' in _rb_src else ''
            if 'LocalDate[] parsed' not in _vdr2:
                problems.append('validateDateRange 未复用解析结果（O3 回退）')
            # 文案是字符串字面量，_gate_src 会屏蔽；用 _src_raw（剥注释保留字符串）判定
            _rb_raw = _src_raw('com/sunlee/bus/support/ReportBuildSupport.java')
            _vdr_raw = _rb_raw.split('public static String validateDateRange')[1][:1200] if 'public static String validateDateRange' in _rb_raw else ''
            if '日期格式不正确：' not in _vdr_raw or '起始日期不能晚于结束日期：' not in _vdr_raw:
                problems.append('validateDateRange 错误文案变化（O3 行为漂移）')
        # ④ O4：TransferServiceImpl 公共骨架存在，两个语义分支薄委托保留
        _cp80t = 'BOOT-INF/classes/com/sunlee/bus/service/impl/TransferServiceImpl.class'
        if _cp80t in jz.namelist():
            _t80 = jz.read(_cp80t)
            for _kw in (b'preloadBalances', b'preloadFromBalances', b'preloadBalancesNullable'):
                if _kw not in _t80:
                    problems.append('TransferServiceImpl.class 缺少 ' + _kw.decode() + '（O4 回退）')
        else:
            problems.append('包内 jar 缺少 TransferServiceImpl.class（O4 回退）')
        _ts_src = _gate_src('com/sunlee/bus/service/impl/TransferServiceImpl.java')
        if _ts_src:
            if 'Function<Object, BigDecimal> converter' not in _ts_src:
                problems.append('TransferServiceImpl 缺少公共骨架 converter（O4 去重回退）')

        # ---- v1.8.75 第六轮：jar 内 class 常量池防退化 ----
        # ① P2-1 四个 DTO 与 P2-2 BatchRemarkSupport 必须存在
        for _cls in ('com/sunlee/sys/common/ValueResult',
                     'com/sunlee/sys/common/ExistsResult',
                     'com/sunlee/sys/common/BatchSaveResult',
                     'com/sunlee/sys/common/UploadResult',
                     'com/sunlee/bus/support/BatchRemarkSupport'):
            _cp = 'BOOT-INF/classes/' + _cls + '.class'
            if _cp not in jz.namelist():
                problems.append('包内 jar 缺少 ' + _cls + '（v1.8.75 未生效）')
        # ② P2-2 子节点判定下沉：接口常量池须含 hasChildren，Controller 不得再含 childQw
        _pi = 'BOOT-INF/classes/com/sunlee/sys/service/IPermissionService.class'
        if _pi in jz.namelist() and b'hasChildren' not in jz.read(_pi):
            problems.append('IPermissionService.class 常量池缺少 hasChildren（P2-2 未生效）')
        for _cc in ('com/sunlee/sys/controller/MenuController',
                    'com/sunlee/sys/controller/PermissionController'):
            _cp = 'BOOT-INF/classes/' + _cc + '.class'
            if _cp in jz.namelist() and b'childQw' in jz.read(_cp):
                problems.append(_cc + '.class 常量池仍含 childQw（P2-2 子节点判定未下沉）')
        # ③ P1-3 会话 fail-closed 锚点（类常量池，注释不参与，天然免疫红线 80/89）
        _srcls = 'BOOT-INF/classes/com/sunlee/sys/service/SessionRevocationSupport.class'
        # ---- v1.8.81：D1/D2/D/前端测试 四项闸门（源码级，独立于 verify）----
        import re as _re81
        _uis = _src_raw('com/sunlee/sys/service/UploadImageService.java')
        if _uis:
            _m = _re81.search(r'public void deleteAfterCommit\([^)]*\)[\s\S]*?\n    }', _uis)
            if not _m or 'catch (Exception e)' not in _m.group(0):
                problems.append('D1 回退：deleteAfterCommit 未用 catch(Exception) 消化非法路径异常')
        else:
            problems.append('D1 闸门：找不到 UploadImageService.java')
        _ts81 = _src_raw('com/sunlee/bus/service/impl/TransferServiceImpl.java')
        if _ts81:
            if 'SqlRowReader::decimalOf' not in _ts81 or 'SqlRowReader::decimalOrNull' not in _ts81:
                problems.append('D2 回退：preload converter 未走 SqlRowReader 无损口径')
            if 'doubleValue()' in _ts81.split('preloadFromBalances(')[-1][:900]:
                problems.append('D2 回退：preloadFromBalances 仍有 doubleValue 中转')
        else:
            problems.append('D2 闸门：找不到 TransferServiceImpl.java')
        _pu81 = _src_raw('com/sunlee/sys/common/PasswordUtil.java')
        if not _pu81 or 'public static boolean verify(' not in _pu81:
            problems.append('D 回退：PasswordUtil 缺少 verify 统一校验入口')
        for _f81 in ('com/sunlee/sys/controller/LoginController.java',
                     'com/sunlee/sys/service/PasswordVerifyService.java'):
            _s81 = _src_raw(_f81)
            if not _s81 or 'PasswordUtil.verify(' not in _s81:
                problems.append('D 回退：' + _f81.split('/')[-1] + ' 未委托 PasswordUtil.verify')
        _pvs81 = _src_raw('com/sunlee/sys/service/PasswordVerifyService.java')
        if _pvs81 and 'legacyMd5Hash(' in _pvs81:
            problems.append('D 回退：PasswordVerifyService 仍内联 legacyMd5Hash 判定')
        _specs81 = [
            'warehouse-front/src/utils/__tests__/dateRange.spec.ts',
            'warehouse-front/src/composables/__tests__/usePermission.spec.ts',
            'warehouse-front/src/router/__tests__/routePermission.spec.ts',
            'warehouse-front/src/api/__tests__/backup.spec.ts',
        ]
        import subprocess as _sp81
        for _sp in _specs81:
            try:
                _tracked = _sp81.check_output(['git', 'ls-files', _sp], cwd=ROOT).decode().strip()
            except Exception:
                _tracked = ''
            if not _tracked:
                problems.append('A 回退：前端 spec 未进版本库: ' + _sp)
        if _srcls in jz.namelist():
            _srbytes = jz.read(_srcls)
            for _kw in (b'consecutiveStatusFailures', b'FAIL_CLOSED_THRESHOLD', b'isWriteRequest'):
                if _kw not in _srbytes:
                    problems.append('SessionRevocationSupport.class 缺少 ' + _kw.decode()
                                    + '（P1-3 fail-closed 未生效）')

    # ---- v1.8.82：依赖三项升版 + 迁移脚本门禁（独立于 verify）----
    _libs82 = jz.namelist()
    for _new82, _old82 in (
            ('BOOT-INF/lib/hutool-all-5.8.42.jar', 'BOOT-INF/lib/hutool-all-5.8.25.jar'),
            ('BOOT-INF/lib/druid-spring-boot-3-starter-1.2.27.jar', 'BOOT-INF/lib/druid-spring-boot-3-starter-1.2.20.jar'),
            ('BOOT-INF/lib/mysql-connector-j-9.5.0.jar', 'BOOT-INF/lib/mysql-connector-j-9.4.0.jar')):
        if _new82 not in _libs82:
            problems.append('包内 jar 缺少 ' + _new82.split('/')[-1] + '（v1.8.82 依赖升版未生效）')
        if _old82 in _libs82:
            problems.append('包内 jar 仍含 ' + _old82.split('/')[-1] + '（v1.8.82 依赖升版回退）')
    if 'mysql/MIGRATION_MANIFEST.md' not in names:
        problems.append('包内缺少 mysql/MIGRATION_MANIFEST.md（v1.8.82 迁移清单未进包）')
    # verify_migrations.py / verify-all.bat 是发布期门禁工具（同 schema_diff.py，不进交付包），源码级校验
    for _vr82 in ('tools/verify_migrations.py', 'tools/verify-all.bat'):
        if not os.path.isfile(os.path.join(ROOT, _vr82)):
            problems.append('仓库缺少 ' + _vr82 + '（v1.8.82 门禁工具丢失）')
    _va82 = os.path.join(ROOT, 'tools/verify-all.bat')
    if os.path.isfile(_va82):
        _vat = open(_va82, 'rb').read().decode('utf-8', 'ignore')
        if 'verify_migrations.py' not in _vat:
            problems.append('verify-all.bat 缺少迁移门禁调用（v1.8.82 P2-6 回退）')

    # ---- v1.8.69 / P1-3：凭证不随交付物分发 ----
    for _bat in ('start.bat', 'setup.bat', 'backup.bat', 'backup-on-exit.bat',
                 'update.bat', 'stop.bat'):
        try:
            _b = zf.read(_bat)
        except KeyError:
            problems.append(f'包内缺少 {_bat}')
            continue
        try:
            _t = _b.decode('gbk')
        except UnicodeDecodeError:
            problems.append(f'包内 {_bat} 不是 GBK 编码 —— 中文 Windows 下会乱码')
            continue
        # 剥 rem / :: 注释行（红线 80/89：注释里会引用历史写法）
        _code = '\n'.join(l for l in _t.split('\r\n')
                           if l.strip() and not l.strip().lower().startswith('rem ')
                           and l.strip() != 'rem' and not l.strip().startswith('::'))
        if '-p123456' in _code or 'DB_PASS=123456' in _code:
            problems.append(f'包内 {_bat} 仍硬编码数据库口令（P1-3 未生效）')
        if 'db.password' not in _code:
            problems.append(f'包内 {_bat} 未读取 db.password（P1-3 未生效）')
    if any(n == 'db.password' or n.endswith('/db.password') for n in names):
        problems.append('包内含 db.password —— 口令不得随交付物分发（P1-3）')
    try:
        _st = zf.read('setup.bat').decode('gbk')
        if 'set /p DB_PASSWORD' not in _st:
            problems.append('包内 setup.bat 未交互询问口令 —— 首次安装会被 fail-closed 卡死')
    except KeyError:
        pass

    # ---- v1.8.66 / v1.8.67：迁移登记第 17 节必须在包内 ----
    try:
        _im = zf.read('mysql/init_migrations.sql').decode('utf-8', 'ignore')
        for _kw in ('第 17 节', 'bus_custody_flow', 'bus_ledger_rebuild', 'uk_stock_flow_event_key'):
            if _kw not in _im:
                problems.append(f'包内 mysql/init_migrations.sql 缺少「{_kw}」（v1.8.66/67 未生效）')
    except KeyError:
        problems.append('包内缺少 mysql/init_migrations.sql')

    if len(names) < 300:
        problems.append(f'条目数异常偏少（{len(names)}），疑似物料缺失')

if problems:
    os.remove(OUT)
    print('\n[ABORT] 安装包完整性校验失败，已删除残包：')
    for p in problems:
        print('  - ' + p)
    raise SystemExit(1)

print(f'\nOK {V} 安装包已生成: {OUT}')
print(f'   条目数: {count}, 大小: {size_mb:.1f} MB')
