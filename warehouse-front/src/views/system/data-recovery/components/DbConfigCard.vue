<template>
  <el-card style="margin-top:16px">
    <template #header>
      <div class="card-header">
        <div class="card-header-left">
          <el-icon class="card-header-icon"><Coin /></el-icon>
          <span>数据库连接配置（只读）</span>
        </div>
        <div class="card-header-actions">
          <el-button link type="primary" @click="loadDbConfig" :loading="configLoading">刷新</el-button>
        </div>
      </div>
    </template>

    <el-alert
      title="以下为系统当前实际连接的数据库。清空类操作最怕「连错库还在猛点确认」，故在此明确展示"
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom:12px"
    >
      连接配置为<b>只读</b>：如需修改，请编辑安装目录下的 <b>application.yml</b>（spring.datasource 段）后重启应用。
      密码一律脱敏展示，本页面不提供「改连接并重连」能力，避免无人值守场景下把应用改到起不来。
    </el-alert>

    <el-descriptions v-if="dbConfig" :column="3" border size="small">
      <el-descriptions-item label="数据库地址">{{ dbConfig.host || '-' }}</el-descriptions-item>
      <el-descriptions-item label="端口">{{ dbConfig.port || '-' }}</el-descriptions-item>
      <el-descriptions-item label="库名">{{ dbConfig.database || '-' }}</el-descriptions-item>
      <el-descriptions-item label="用户名">{{ dbConfig.username || '-' }}</el-descriptions-item>
      <el-descriptions-item label="密码">{{ dbConfig.password }}</el-descriptions-item>
      <el-descriptions-item label="连接池">{{ dbConfig.poolType || '-' }}</el-descriptions-item>
      <el-descriptions-item label="驱动">{{ dbConfig.driver || '-' }}</el-descriptions-item>
      <el-descriptions-item label="初始/最小连接">
        {{ dbConfig.initialSize ?? '-' }} / {{ dbConfig.minIdle ?? '-' }}
      </el-descriptions-item>
      <el-descriptions-item label="最大连接">{{ dbConfig.maxActive ?? '-' }}</el-descriptions-item>
    </el-descriptions>
    <div v-else style="text-align:center;color:#999;padding:16px">
      {{ configLoading ? '正在读取连接配置…' : '暂无连接配置' }}
    </div>

    <div style="margin-top:10px">
      <span style="color:#909399;font-size:12px;word-break:break-all">JDBC URL：{{ dbConfig?.url || '-' }}</span>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { Coin } from '@element-plus/icons-vue'
import type { DbConfig } from '@/composables/usePurgeConfig'

defineProps<{
  dbConfig: DbConfig | null
  configLoading: boolean
  loadDbConfig: () => Promise<void>
}>()
</script>

<style scoped lang="scss">
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-header-left {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  font-weight: 600;
  font-size: var(--font-size-lg);
  color: var(--text-primary);
}

.card-header-icon {
  color: var(--primary-color);
  font-size: 20px;
}

.card-header-actions {
  display: flex;
  gap: var(--spacing-sm);
}
</style>
