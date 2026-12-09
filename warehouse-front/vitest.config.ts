import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { resolve } from 'path'

/**
 * v1.8.75 / P1-2：前端单元测试配置。
 *
 * <p>为什么单独一个配置文件而不是并进 vite.config.ts：
 * ① `vue-tsc -b`（build 的第一步）会对 vite.config.ts 做类型检查，引入 vitest 类型会扩大
 *    生产构建的类型面；② 测试环境（jsdom）与开发/构建环境（浏览器）差异需要独立声明，
 *    避免测试配置污染构建产物。
 *
 * <p>路径别名与 vite.config.ts 保持一致（`@` → src），否则测试里的 `@/utils/request`
 * 无法解析。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': resolve(__dirname, 'src')
    }
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.{test,spec}.ts'],
    // 关闭全局 API：显式 import { describe, it, expect }，避免与项目既有全局变量混淆
    globals: false,
    // 拦截器里有动态 import('@/stores/auth')，给异步断言留出微任务窗口
    testTimeout: 10000
  }
})
