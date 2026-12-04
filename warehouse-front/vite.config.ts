import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { resolve } from 'path'
import { readFileSync } from 'fs'

/**
 * v1.8.61：构建期读取后端 pom.xml 的 <version>，注入全局常量 __APP_VERSION__。
 * 背景：侧栏页脚版本号此前硬编码 'v1.0.0'，与实际交付版本（v1.8.60）长期不符。
 * 改为单一真源 = 后端 pom 版本号，前端发版不会再漂移；读取失败时回落 '0.0.0' 且不阻断构建。
 */
function readBackendVersion(): string {
  try {
    const pomPath = resolve(__dirname, '../warehouse-back/pom.xml')
    // 先剔除 <parent> 块，否则会取到 spring-boot-starter-parent 的版本号
    const pom = readFileSync(pomPath, 'utf-8').replace(/<parent>[\s\S]*?<\/parent>/, '')
    const matched = pom.match(/<version>([^<]+)<\/version>/)
    return matched ? matched[1].trim() : '0.0.0'
  } catch {
    return '0.0.0'
  }
}

export default defineConfig({
  plugins: [vue()],
  define: {
    __APP_VERSION__: JSON.stringify(readBackendVersion())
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
    chunkSizeWarningLimit: 1500,
    rollupOptions: {
      output: {
        manualChunks: {
          'echarts-vendor': ['echarts'],
          'element-plus-vendor': ['element-plus', '@element-plus/icons-vue'],
          'vue-vendor': ['vue', 'vue-router', 'pinia']
        }
      }
    }
  }
})
