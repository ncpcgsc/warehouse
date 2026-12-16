<template>
  <el-container class="layout-container">
    <el-aside
      :width="isCollapse ? 'var(--sidebar-collapsed-width)' : 'var(--sidebar-width)'"
      class="layout-aside"
      :class="{ 'aside-open': isMobile && !isCollapse }"
    >
      <Sidebar :is-collapse="isCollapse" />
    </el-aside>
    <el-container class="layout-wrapper">
      <el-header class="layout-header" height="var(--header-height)">
        <Header :is-collapse="isCollapse" @toggle-collapse="isCollapse = !isCollapse" />
      </el-header>
      <TabsBar />
      <el-main class="layout-main">
        <router-view />
      </el-main>
    </el-container>
    <!-- UI 优化：窄屏抽屉遮罩，点击空白处收起侧栏 -->
    <div v-if="isMobile && !isCollapse" class="mobile-drawer-mask" @click="isCollapse = true" />
  </el-container>
</template>

<script setup lang="ts">
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import Sidebar from './components/Sidebar.vue'
import Header from './components/Header.vue'
import TabsBar from './components/TabsBar.vue'

const isCollapse = ref(localStorage.getItem('sidebar_collapsed') === 'true')

// UI 优化：窄屏（< 900px）侧栏改为抽屉，默认收起；宽屏沿用用户历史折叠偏好。
// 用 matchMedia 监听断点变化，进出窄屏时同步抽屉状态，纯展示层逻辑，不涉及业务数据。
const MOBILE_QUERY = '(max-width: 900px)'
const isMobile = ref(false)
let mql: MediaQueryList | null = null
const syncMobile = (matches: boolean) => {
  isMobile.value = matches
  if (matches) isCollapse.value = true // 进入窄屏收起抽屉
}
const onMediaChange = (e: MediaQueryListEvent) => syncMobile(e.matches)

onMounted(() => {
  mql = window.matchMedia(MOBILE_QUERY)
  syncMobile(mql.matches)
  mql.addEventListener('change', onMediaChange)
})
onBeforeUnmount(() => mql?.removeEventListener('change', onMediaChange))

watch(isCollapse, (val) => {
  localStorage.setItem('sidebar_collapsed', String(val))
})
</script>

<style scoped>
.layout-container {
  height: 100vh;
  overflow: hidden;
}

.layout-aside {
  background: linear-gradient(180deg, var(--sidebar-bg) 0%, var(--sidebar-bg-light) 100%);
  transition: width var(--transition-base), box-shadow var(--transition-base);
  overflow: hidden;
  box-shadow: var(--shadow-lg);
  position: relative;
  z-index: 10;
}

.layout-aside::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 1px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.1) 0%, rgba(255, 255, 255, 0.05) 50%, rgba(255, 255, 255, 0.1) 100%);
  pointer-events: none;
}

.layout-wrapper {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: all var(--transition-base);
}

.layout-header {
  background: var(--bg-primary);
  box-shadow: var(--shadow-sm);
  padding: 0 var(--spacing-lg);
  display: flex;
  align-items: center;
  border-bottom: 1px solid var(--border-light);
  position: relative;
  z-index: 5;
  border-top: 3px solid transparent;
  background-image: linear-gradient(var(--bg-primary), var(--bg-primary)), var(--primary-gradient);
  background-origin: border-box;
  background-clip: padding-box, border-box;
  backdrop-filter: blur(8px);
  transition: box-shadow var(--transition-base);
}

.layout-header::after {
  content: '';
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  height: 1px;
  background: linear-gradient(90deg, transparent 0%, rgba(var(--primary-rgb), 0.2) 20%, rgba(var(--primary-rgb), 0.4) 50%, rgba(var(--primary-rgb), 0.2) 80%, transparent 100%);
  pointer-events: none;
}

.layout-header:hover {
  box-shadow: var(--shadow-md);
}

.layout-main {
  background: var(--bg-secondary);
  padding: var(--spacing-lg);
  overflow-y: auto;
  flex: 1;
  transition: background var(--transition-base);
}

.layout-main::-webkit-scrollbar {
  width: 6px;
  height: 6px;
}

.layout-main::-webkit-scrollbar-track {
  background: transparent;
}

.layout-main::-webkit-scrollbar-thumb {
  background: rgba(0, 0, 0, 0.15);
  border-radius: 3px;
  transition: background var(--transition-fast);
}

.layout-main::-webkit-scrollbar-thumb:hover {
  background: rgba(0, 0, 0, 0.25);
}

/* ============================================
   UI 优化：窄屏响应式（抽屉侧栏 + 主区自适应内边距）
   桌面端保持原有 240px / 68px 行为不变，仅在 < 900px 生效。
   ============================================ */
.mobile-drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 8; /* 低于侧栏(10)、高于主区，点击空白处收起抽屉 */
  background: var(--bg-overlay);
  animation: mask-fade-in 0.2s ease;
}

@keyframes mask-fade-in {
  from { opacity: 0; }
  to { opacity: 1; }
}

@media (max-width: 900px) {
  .layout-aside {
    position: fixed;
    top: 0;
    left: 0;
    bottom: 0;
    height: 100vh;
    z-index: 10;
    width: var(--sidebar-width) !important; /* 抽屉态始终展开宽度，忽略折叠 */
    transform: translateX(-100%);
    transition: transform var(--transition-base), box-shadow var(--transition-base);
  }

  .layout-aside.aside-open {
    transform: translateX(0);
    box-shadow: var(--shadow-xl);
  }

  .layout-main {
    padding: var(--spacing-md);
  }

  .layout-header {
    padding: 0 var(--spacing-md);
  }

  /* 窄屏下让主区占满，避免为固定定位的侧栏预留空间 */
  .layout-wrapper {
    width: 100%;
  }
}

@media (max-width: 600px) {
  .layout-main {
    padding: var(--spacing-sm);
  }
}
</style>
