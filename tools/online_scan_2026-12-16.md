# 在线依赖漏洞扫描记录（阶段 2 / I-3，2026-12-16）

> 工具：`tools/osv_scan.py`（后端，Maven 坐标 → OSV api.osv.dev）+ `npm audit`（前端，registry.npmjs.org）。
> 口径：report-only，不阻断构建；结论需人工评估（升级 / 登记豁免 / 接受风险）。
> 离线兜底仍是 `tools/verify_cve_watchlist.py`（CI 必跑、零网络）。

## 一、前端（`warehouse-front`，npm audit）

**修复前**（原始锁文件）：24 条 —— critical 2 / high 11 / moderate 11。

**已执行的非破坏性修复**（`npm audit fix` + `npm install vue@^3.5.42`）：

| 包 | 原版本 → 新版本 | 说明 |
|---|---|---|
| axios | 1.16.1 → 1.22.0 | 原 high（原型污染篡改请求构造）已消 |
| vue / @vue/server-renderer | 3.5.34 → 3.5.47 | 原 high（属性名黑名单 XSS，SSR 场景）已消 |
| vite | 6.4.2 → 6.4.6 | 随锁文件内兼容范围上浮 |
| postcss / nanoid / immutable / follow-redirects / form-data / source-map-js / brace-expansion | 补丁线上浮 | 原 high 已消 |

**修复后**：14 条 —— critical 2 / high 1 / moderate 11。验证：`npx vitest run` 11 文件 / 79 用例全绿。

**残留明细与处置建议**：

| 包 | 严重度 | 范围 | 性质 | 建议 |
|---|---|---|---|---|
| vitest → tinypool / @vitest/mocker / vite-node / esbuild | critical 2 / moderate 4 | 需 vitest 5.x（跨主版本） | **仅开发/测试期**，不打进 dist | 单独立升级项：vitest 2→5（配置与用例 API 需回归） |
| vite | high | 需随 vitest 5 升级 | **仅开发服务器**（`vite dev`），生产由 jar 内置静态资源提供 | 同上，与 vitest 一批升级 |
| vue-tsc → @vue/language-core / minimatch | moderate | 需 vue-tsc 3.x | **仅构建期**类型检查 | 随 TypeScript 升级批次处理 |
| @vue/test-utils → js-beautify / editorconfig / glob | moderate | 需 2.4.x 回退（不可取） | **仅测试期** | 暂接受；不进入产物 |
| echarts | moderate | < 6.1.0（修复 6.1.0，跨主版本） | **运行时**（XSS advisory） | 阶段 5 做 ECharts 按需引入时一并评估升 6.x；升级前确认 tooltip/formatter 不渲染未转义 HTML |

结论：**运行时依赖的高危项已清零**；残留为开发/构建期工具链（需跨主版本升级，另立项）与 ECharts 1 项 moderate（运行时，阶段 5 窗口处理）。

## 二、后端（`warehouse-back`，`mvn dependency:list` 84 个运行时坐标 → OSV）

**命中**：15 个包 / 71 条（CRITICAL 9 / HIGH 27 / MODERATE 25 / LOW 10）。

| 包 | 当前版本 | 命中数（最高级别） | 修复线（OSV 给出） |
|---|---|---|---:|
| tomcat-embed-core | 10.1.44（Boot BOM） | 22（**7 CRITICAL**） | 10.1.58 / 11.0.25 / 9.0.121 |
| spring-webmvc / spring-core / spring-expression / spring-web | 6.2.10 | 20（2 CRITICAL / 4 HIGH） | 6.2.19 线 |
| jackson-databind / jackson-core | 2.19.2 | 16（8 HIGH） | 2.19.x 更高补丁 / 2.21.7+ |
| logback-core | 1.5.18 | 4（1 MODERATE） | 1.5.19+（部分 1.5.33+） |
| micrometer-core | 1.15.3 | 2（2 HIGH） | 1.15.12 / 1.16.6 |
| spring-boot / autoconfigure / actuator / devtools | 3.5.5 | 5（4 HIGH / 1 MODERATE） | 3.5.14 线（部分 3.5.12） |
| commons-lang3 / log4j-api | 3.17.0 / 2.24.3 | 各 1（MODERATE） | 3.18.0 / 2.25.5+ |

**处置建议（本轮不擅自升级，属独立变更）**：

1. 统一处置方式是**升级 Spring Boot 父版本**（BOM 联动 Tomcat / Jackson / Spring Framework / Micrometer / Logback 全线补丁）。
   OSV 给出的目标线为 **3.5.14**（或更新 3.5.x 补丁）；本地 `.m2` 当前只缓存到 **3.5.9**（Tomcat 10.1.50 / Jackson 2.19.4 / logback 1.5.22 / spring 6.2.15），
   不足以清零，需联网拉取新 BOM 后离线固化。
2. 升级属"构建链 + 运行时依赖"变更，须单独一轮：全量测试（1027）+ 账本不变量 + 换包 + 32 页冒烟；
   不建议与阶段 4/5 的源码/产物重构混在同一提交里（回滚边界会糊）。
3. 现实暴露面备注（不等于豁免）：本项目为内网部署单体，Tomcat 反向代理场景（AJP、DIGEST、FORM 认证、WebDAV）未启用，
   Spring 路径被 Sa-Token 拦截器全量覆盖；但 CRITICAL 条目仍应在本季度内升级清零。

## 三、常态化配置

- `.github/dependabot.yml`：maven（`/warehouse-back`，weekly）+ npm（`/warehouse-front`，weekly）+ github-actions（monthly）。
- 复跑方式（需联网）：
  ```bash
  cd warehouse-back && mvn -o -B dependency:list -DoutputFile=deps.txt -DincludeScope=runtime
  python ../tools/osv_scan.py deps.txt
  cd ../warehouse-front && npm audit
  ```
- 本轮未把在线扫描放进 CI：CI 运行环境无外网保证，且扫描结果需人工评估；CI 继续跑离线 watchlist 门禁。
