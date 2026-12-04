<template>
  <div class="not-found">
    <div class="not-found-content">
      <div class="error-code">404</div>
      <p class="error-desc">抱歉，您访问的页面不存在</p>
      <el-button type="primary" @click="$router.push('/dashboard')">返回首页</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
</script>

<style scoped>
.not-found {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 70vh;
}
.not-found-content {
  text-align: center;
}
.error-code {
  font-size: 96px;
  font-weight: 800;
  background: linear-gradient(135deg, #3b82f6, #6366f1);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}
.error-desc {
  color: #94a3b8;
  font-size: 16px;
  margin: 16px 0 24px;
}
</style>
