import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import { resolve } from 'path'
import { existsSync, readFileSync } from 'fs'
import {
  assertVersionInHtml,
  injectVersionIntoHtml,
  resolveAppVersion
} from './src/utils/appVersion'

/**
 * v1.8.61：构建期读取后端 pom.xml 的 <version>，注入全局常量 __APP_VERSION__。
 * 背景：侧栏页脚版本号此前硬编码 'v1.0.0'，与实际交付版本（v1.8.60）长期不符。
 * 改为单一真源 = 后端 pom 版本号，前端发版不会再漂移。
 *
 * v1.8.83：① 读取失败不再回落 '0.0.0'，改为构建直接失败（fail-closed）；
 *          ② 版本串同时注入入口 index.html 的 <meta name="app-version">，
 *             现场一条 `curl /` 即可确认部署版本，无需先知道带 hash 的 chunk 文件名。
 * 解析/注入的纯函数在 src/utils/appVersion.ts（有单测），本文件只负责文件 IO。
 */
const POM_PATH = resolve(__dirname, '../warehouse-back/pom.xml')

function readBackendVersion(): string {
  let pom: string
  try {
    pom = readFileSync(POM_PATH, 'utf-8')
  } catch (error) {
    throw new Error(`[app-version] 读取后端 pom 失败：${POM_PATH}（${(error as Error).message}）`)
  }
  return resolveAppVersion(pom, POM_PATH)
}

const APP_VERSION = readBackendVersion()

/**
 * 把版本串写进入口页，并在产物落盘后读回来核对一遍。
 * 写 = transformIndexHtml，读回来 = closeBundle，两者都过才算注入成功。
 */
function appVersionPlugin(version: string): Plugin {
  return {
    name: 'warehouse-app-version',
    transformIndexHtml(html) {
      return injectVersionIntoHtml(html, version)
    },
    closeBundle() {
      const outHtml = resolve(__dirname, 'dist/index.html')
      if (!existsSync(outHtml)) return // dev server 不产出 dist，跳过自校验
      assertVersionInHtml(readFileSync(outHtml, 'utf-8'), version)
      console.log(`[app-version] dist/index.html 自校验通过，版本串 = ${version}`)
    }
  }
}

export default defineConfig({
  plugins: [vue(), appVersionPlugin(APP_VERSION)],
  define: {
    __APP_VERSION__: JSON.stringify(APP_VERSION)
  },
  resolve: {
    alias: {
      '@': resolve(__dirname, 'src')
    }
  },
  server: {
    port: 5173,
    host: '0.0.0.0',
    proxy: {
      '/api': {
        target: 'http://localhost:8081',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/api/, '')
      }
    }
  },
  build: {
    // v1.8.83-fix / 第 3 批 R2-4：阈值由 1500 收回到 500（Vite 默认量级）。
    // 1500 是当初为了「不打印 echarts-vendor 1036KB / element-plus-vendor 1071KB 警告」
    // 而调高的（实测 echarts-vendor 1,036,314 B / element-plus-vendor 1,071,461 B），
    // 等于把首屏体积债务静音。改回 500 后构建日志会如实报警，
    // 但阈值只影响日志、不影响产物字节（已实测 dist 逐字节一致）。
    // 真正降体积需按需引入 echarts/core 与 Element Plus 自动导入（32+ 页面逐页联调），
    // 属破坏性契约变更面，本批不做；由 tools/verify_bundle_size.py 锁住不继续增长。
    chunkSizeWarningLimit: 500,
    rollupOptions: {
      output: {
        // 阶段 5 / C3：ECharts 改为按需引入（echarts/core + echarts/charts + ...），
        // 模块 id 不再是单个 'echarts'，故用函数式分包按 node_modules 路径归组（含 zrender）。
        manualChunks(id) {
          if (id.includes('node_modules/echarts') || id.includes('node_modules/zrender')) return 'echarts-vendor'
          if (id.includes('node_modules/element-plus') || id.includes('node_modules/@element-plus')) return 'element-plus-vendor'
          if (id.includes('node_modules/vue') || id.includes('node_modules/vue-router') || id.includes('node_modules/pinia')) return 'vue-vendor'
          return undefined
        }
      }
    }
  }
})
