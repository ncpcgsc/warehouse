/// <reference types="vite/client" />

/** v1.8.61：构建期由 vite.config.ts 从后端 pom.xml 注入的应用版本号 */
declare const __APP_VERSION__: string

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<{}, {}, any>
  export default component
}

declare module 'nprogress'
