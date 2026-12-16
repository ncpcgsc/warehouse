<template>
  <div class="page-container data-recovery-page">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">备份/恢复数据</h1>
      <p class="page-header-desc">SQL 备份恢复、Excel 数据备份与覆盖导入（仅超级管理员可用）</p>
    </div>

    <!--
      v1.8.42：将原 1036 行的单一页面拆分为 4 个职责单一的卡片子组件：
      · ExcelBackupCard  — Excel 备份/导入
      · DbConfigCard     — 数据库连接配置只读展示
      · PurgeCard        — 五类多选清空数据
      · SnapshotRestoreCard — 从快照恢复 + 快照整理
      页面只负责权限判定、共享状态（useDataGuard / usePurgeConfig）和组件编排。
    -->
    <ExcelBackupCard
      :can-export="canExport"
      :can-import="canImport"
      :ensure-password-verified="ensurePasswordVerified"
    />

    <!--
      v1.8.66 / H-02 阶段 1：账本重建只读预检。
      放在导入卡片正下方 —— 它回答的正是「现在导入会怎样」这个问题。
      只读，不消费确认码，因此不需要密码门。
    -->
    <LedgerPrecheckCard v-if="canPrecheck" />

    <DbConfigCard
      v-if="canViewConfig"
      :db-config="dbConfig"
      :config-loading="configLoading"
      :load-db-config="loadDbConfig"
    />

    <PurgeCard
      v-if="canPurge"
      :db-config="dbConfig"
      v-model:purge-targets="purgeTargets"
      v-model:plan-expire-seconds="planExpireSeconds"
      :ensure-password-verified="ensurePasswordVerified"
      :load-db-config="loadDbConfig"
      :config-loading="configLoading"
    />

    <SnapshotRestoreCard
      v-if="canRestore"
      :ensure-password-verified="ensurePasswordVerified"
      v-model:plan-expire-seconds="planExpireSeconds"
      :load-db-config="loadDbConfig"
    />
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { usePermission } from '@/composables/usePermission'
import { useDataGuard } from '@/composables/useDataGuard'
import { usePurgeConfig } from '@/composables/usePurgeConfig'
import ExcelBackupCard from './components/ExcelBackupCard.vue'
import LedgerPrecheckCard from './components/LedgerPrecheckCard.vue'
import DbConfigCard from './components/DbConfigCard.vue'
import PurgeCard from './components/PurgeCard.vue'
import SnapshotRestoreCard from './components/SnapshotRestoreCard.vue'

const { hasPermission } = usePermission()

// 按钮级权限码：与 sys_permission 287/288 对应（excel:export / excel:import）。
// v1.8.23 起本菜单整棵子树仅超级管理员可用（超管持 *:* 自动通过；
// 系统管理员角色 rid=8 的授权已撤回）。页面可见性由路由 backup:view 控制。
const canExport = computed(() => hasPermission('excel:export'))
const canImport = computed(() => hasPermission('excel:import'))
// v1.8.66 / H-02：账本重建只读预检（权限码 296 ledger:precheck，不授予任何角色，仅超管）
const canPrecheck = computed(() => hasPermission('ledger:precheck'))
// v1.8.24：数据库连接配置只读展示 / 清空数据（290 purge:view / 291 purge:execute）
const canViewConfig = computed(() => hasPermission('purge:view'))
const canPurge = computed(() => hasPermission('purge:execute'))
// v1.8.26：从快照恢复复用既有权限码 backup:restore（v1.8.23 起仅授超管，本版无新增迁移）
const canRestore = computed(() => hasPermission('backup:restore'))

// 共享状态：高危操作密码门 + 连接配置/清除目标
const { ensurePasswordVerified, planExpireSeconds } = useDataGuard()
const { dbConfig, purgeTargets, configLoading, loadDbConfig } = usePurgeConfig()
</script>

