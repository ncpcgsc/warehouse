<!--
  品牌标识（v1.8.61）
  背景：此前侧栏与登录页均使用 Element Plus 通用图标 <Box />，与任何后台模板无差别，
  系统缺少可识别的自有标识。此处自绘「齿轮」标记 —— 备品备件即机械备件，齿轮是最直观的语义符号。
  渐变取品牌主色 #2563eb → 品牌辅色 #0ea5e9，与 --brand-gradient 保持一致。
  尺寸自适应：24px（折叠侧栏）~ 68px（登录页）均可清晰辨认。
-->
<template>
  <svg
    class="brand-logo"
    :width="size"
    :height="size"
    viewBox="0 0 48 48"
    role="img"
    aria-label="备品备件库存管理系统"
  >
    <title>备品备件库存管理系统</title>
    <defs>
      <linearGradient :id="gradientId" x1="0" y1="0" x2="1" y2="1">
        <stop offset="0%" stop-color="#2563eb" />
        <stop offset="100%" stop-color="#0ea5e9" />
      </linearGradient>
    </defs>
    <rect x="2" y="2" width="44" height="44" rx="12" :fill="`url(#${gradientId})`" />
    <g fill="#ffffff">
      <circle cx="24" cy="24" r="10" />
      <rect
        v-for="n in 8"
        :key="n"
        x="21.2"
        y="6.5"
        width="5.6"
        height="8"
        rx="1.6"
        :transform="`rotate(${(n - 1) * 45} 24 24)`"
      />
    </g>
    <circle cx="24" cy="24" r="4.6" :fill="`url(#${gradientId})`" />
  </svg>
</template>

<script setup lang="ts">
import { useId } from 'vue'

withDefaults(defineProps<{ size?: number | string }>(), {
  size: 28
})

// 同一页面可能同时存在多个实例（侧栏 + 页头），渐变 id 必须唯一，否则 url(#id) 指向被覆盖的定义
const gradientId = `brandLogoGrad${useId().replace(/[^a-zA-Z0-9_-]/g, '')}`
</script>

<style scoped>
.brand-logo {
  display: block;
  flex-shrink: 0;
}
</style>
