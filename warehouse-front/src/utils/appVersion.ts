/**
 * v1.8.83 / 版本串可核验性修复：构建期版本号解析与注入的纯函数。
 *
 * <p>背景：v1.8.61 起版本号已改为从后端 pom.xml 单一真源注入 `__APP_VERSION__`，方向是对的，
 * 但版本串只被侧栏（布局组件）引用，被 Vite 拆成**懒加载 chunk**；入口 `index.html` 里没有任何
 * 版本标识。后果：现场想确认"部署的是哪一版前端"，必须先知道带 hash 的 chunk 文件名，或
 * grep 整个 assets 目录（v1.8.83 验收就是这么绕道取证的），一条 `curl /` 拿不到版本。
 *
 * <p>本模块做两件事：
 * ① 把"pom 文本 → 版本号"的解析抽成纯函数，便于单测与拦截实验；
 * ② 提供入口页 `%APP_VERSION%` 占位替换，并补齐 v1.8.61 遗留的 fail-open 口子 —— 解析失败
 *    不再静默回落 `0.0.0`，而是直接抛错让构建失败（宁可构建失败，也不能产出错版本的前端）。
 *
 * <p>约束：本文件位于 `src/` 下，会被 tsconfig.app.json（未开 node types）类型检查，
 * 因此**禁止引入 node 内置模块**；文件读取留在 vite.config.ts 的 node 上下文里。
 */

/** index.html 中由构建期替换的版本占位符 */
export const APP_VERSION_PLACEHOLDER = '%APP_VERSION%'

/** 占位符替换后写入的 meta 名，供现场一条 curl 确认部署版本 */
export const APP_VERSION_META_NAME = 'app-version'

/** 视为"未取到版本"的哨兵值：历史上 readBackendVersion 静默回落此值 */
export const UNRESOLVED_VERSION = '0.0.0'

/**
 * 从 pom.xml 文本解析项目版本号。
 *
 * <p>必须先剔除 `<parent>` 块，否则会命中 spring-boot-starter-parent 的版本号
 * （v1.8.61 踩过的坑）。`<version>` 前通常有若干制表符，故不锚定行首。
 *
 * @returns 解析不到、或解析到空串时返回 null（态度由调用方决定）
 */
export function parsePomVersion(pom: string): string | null {
  if (!pom) return null
  const withoutParent = pom.replace(/<parent>[\s\S]*?<\/parent>/, '')
  const matched = withoutParent.match(/<version>([^<]+)<\/version>/)
  if (!matched) return null
  const version = matched[1].trim()
  return version.length > 0 ? version : null
}

/**
 * 严格取版本：解析不到、或得到哨兵值 `0.0.0` 一律抛错（fail-closed）。
 *
 * <p>v1.8.61 的实现是 `catch { return '0.0.0' }`——读不到 pom 时构建照过，界面上悄悄显示
 * `v0.0.0`，属于与"硬编码 v1.0.0"同类的静默漂移，只是方向相反。这里改为抛错。
 *
 * @param pomPath 仅用于报错信息，便于定位是哪个 pom 出问题
 */
export function resolveAppVersion(pom: string, pomPath = 'pom.xml'): string {
  const version = parsePomVersion(pom)
  if (!version) {
    throw new Error(`[app-version] 无法从 ${pomPath} 解析 <version>，拒绝以空版本构建`)
  }
  if (version === UNRESOLVED_VERSION) {
    throw new Error(
      `[app-version] ${pomPath} 的版本为哨兵值 ${UNRESOLVED_VERSION}，拒绝构建（防版本串静默漂移）`
    )
  }
  return version
}

/** 入口页 meta 锚点：必须是带 name="app-version" 的那条，光有占位符字符不算 */
const APP_VERSION_META_PATTERN = /<meta\s+name="app-version"\s+content="%APP_VERSION%"\s*\/?>/

/**
 * 把 index.html 的 `%APP_VERSION%` 占位替换为真实版本。
 *
 * <p>占位缺失即抛错：如果哪天有人删掉 meta 或改了占位符写法，构建必须失败，
 * 否则又会退回"入口页查不到版本"的旧状态。
 *
 * <p>判定必须锚定整条 meta（v1.8.83 拦截实验实测）：注释里也出现过字面 `%APP_VERSION%`，
 * 只判"文本里有没有占位符"会让删掉 meta 的坏样本蒙混过关，必须整条 meta 匹配。
 */
export function injectVersionIntoHtml(html: string, version: string): string {
  if (!APP_VERSION_META_PATTERN.test(html)) {
    throw new Error(
      `[app-version] index.html 缺少 <meta name="${APP_VERSION_META_NAME}" content="${APP_VERSION_PLACEHOLDER}">，版本串无法注入入口页`
    )
  }
  // 用 split/join 而非 String.replace：版本串若含 `$&` 之类替换语义不会被误解释
  const injected = html.split(APP_VERSION_PLACEHOLDER).join(version)
  if (injected.includes(APP_VERSION_PLACEHOLDER)) {
    throw new Error(`[app-version] index.html 替换后仍残留 ${APP_VERSION_PLACEHOLDER}`)
  }
  return injected
}

/**
 * 构建产物自校验：dist/index.html 必须已带 `name="app-version"` 且 content 等于当前版本。
 *
 * <p>为什么还要再查一遍：`transformIndexHtml` 是"写进去"，本函数是"读回来"。
 * 只有读回来核对过，才能证明最终落到磁盘的入口页确实带版本串（防插件顺序/产物覆盖等意外）。
 */
export function assertVersionInHtml(html: string, version: string): void {
  if (!html.includes(`name="${APP_VERSION_META_NAME}"`)) {
    throw new Error(`[app-version] 产物 index.html 缺少 name="${APP_VERSION_META_NAME}" 元信息`)
  }
  if (!html.includes(`content="${version}"`)) {
    throw new Error(`[app-version] 产物 index.html 未注入版本串 ${version}`)
  }
}
