# C3 分包深化方案（2026-12-15，长期项，本批不实施）

## 现状（实测/门禁）

- 产物：`dist` 102 文件 / 3,157,334 B（`tools/verify_bundle_size.py` 基线）。
- 最大 chunk：`element-plus-vendor` 1,071,461 B；次大 `echarts-vendor` 1,036,314 B；
  门禁 R2 上限 1,100,000 B（余量约 28 KB）。
- `vite.config.ts` 已配 3 个 manualChunks：`echarts-vendor` / `element-plus-vendor` / `vue-vendor`；
  `chunkSizeWarningLimit: 500`（不静音告警）。
- 路由已全量懒加载：`router/index.ts` 38 处 `component: () => import(...)`，静态 `component: X` 为 0。
  因此“路由级分包”已没有剩余空间，C3 的唯一有效方向是**第三方库按需引入**。

## 为什么本批不实施

1. 按需引入 Element Plus（`element-plus/es` + 组件自动注册）与 ECharts（`echarts/core` + 按需图表/组件）
   会改变全局组件注册与图表 API 的可用面，涉及 32+ 页面；单靠构建通过不能证明浏览器运行时无回归。
2. 现场仍运行 v1.8.83 已发布 jar（`48349e97…`），本轮纪律是“不擅自换包/发布”；
   产物结构变更必须在独立发布窗口内与后端一起闭环。
3. 现有门禁只能锁“不增长”，不能证明新分包在浏览器里逐页可用；缺少 32 页冒烟清单前不宜动产物。

## 推荐分步（需进入专门发布窗口后执行）

1. **准备**：建立 32+ 页面冒烟清单（路由名 → 关键交互 → 截图/断言），
   用当前 dist 跑一遍作为对照基线；确认 `verify_bundle_size.py` 正样本 PASS。
2. **ECharts 按需化（先做，收益最大且面较窄）**：
   `echarts/core` + 仅注册实际使用的 Bar/Line/Pie 与 Grid/Tooltip/Legend 等组件；
   改 `src/composables/useECharts.ts` 一处集中封装，页面仍用 `setOption`。
   验证：`vue-tsc -b` + vitest 79/79 + 全图表页冒烟 + 产物体积对比。
3. **Element Plus 自动导入（后做）**：引入 `unplugin-vue-components` / `unplugin-auto-import`，
   逐页核对 `ElMessage`/`ElMessageBox` 等命令式 API 的引入，防止运行时 `undefined`。
4. **门禁同步**：体积下降后再收紧 `BASE_TOTAL` / `BASE_MAX_CHUNK`；
   `VENDORS` 登记项随分包结构变更同步更新（先改门禁常量、再改配置，顺序不可反）。
5. **发布闭环**：与 B1 的主源码拆分（两个新 support 类）在同一次打包/部署中落地，
   避免仓库源码与现场 jar 长期 drift。

## 本批动作

- 仅新增本方案文档；`vite.config.ts`、`dist`、`verify_bundle_size.py` 均未改动。
- `verify_bundle_size.py` 继续按原基线锁住“不增长”。
