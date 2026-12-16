<template>
  <div class="card-header">
    <div class="card-header-left">
      <div class="header-icon-wrap" :class="iconClass">
        <el-icon class="header-icon"><slot name="icon" /></el-icon>
      </div>
      <div class="header-text-group">
        <span class="header-title">{{ title }}</span>
        <span class="header-subtitle">{{ subtitle }}</span>
      </div>
    </div>
    <div class="card-header-right">
      <el-radio-group v-model="typeModel" size="small">
        <el-radio-button value="today">今天</el-radio-button>
        <el-radio-button value="yesterday">昨天</el-radio-button>
        <el-radio-button value="week">本周</el-radio-button>
        <el-radio-button value="month">本月</el-radio-button>
        <el-radio-button value="quarter">本季</el-radio-button>
        <el-radio-button value="year">本年</el-radio-button>
        <el-radio-button value="custom">自定义</el-radio-button>
      </el-radio-group>
      <el-date-picker
        v-model="rangeModel"
        type="daterange"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        size="small"
        value-format="YYYY-MM-DD"
        :disabled="typeModel !== 'custom'"
        @change="emit('change')"
        style="margin-left: 8px;"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { getDateRange } from '@/utils/dateRange'

/**
 * v1.8.84 / P2：进销分析三页（报表管理 / 进销金额分析 / 进销备品备件分析）的图表卡片头部。
 * 原三页各写两份「图标 + 标题 + 快捷区间 + 自定义日期」，模板与样式共 6 处重复，收敛为一份。
 *
 * 交互口径与原页面一致：
 * - 快捷区间切到非「自定义」：按该区间刷新日期并触发 change（父组件据此重新加载）
 * - 切到「自定义」：仅启用日期选择器，不触发加载
 * - 日期选择器变更：触发 change
 */
const props = defineProps<{
  /** 快捷区间类型：today / yesterday / week / month / quarter / year / custom */
  type: string
  /** 生效日期区间 [startDate, endDate]（YYYY-MM-DD） */
  range: string[]
  title: string
  subtitle: string
  /** 图标底色类：inport-icon-wrap（入库）/ outbound-icon-wrap（出库） */
  iconClass: 'inport-icon-wrap' | 'outbound-icon-wrap'
}>()

const emit = defineEmits<{
  (e: 'update:type', value: string): void
  (e: 'update:range', value: string[]): void
  (e: 'change'): void
}>()

const typeModel = computed({
  get: () => props.type,
  set: (val: string) => {
    emit('update:type', val)
    if (val !== 'custom') {
      const r = getDateRange(val)
      emit('update:range', [r.startDate, r.endDate])
      emit('change')
    }
  }
})

const rangeModel = computed({
  get: () => props.range,
  set: (val: string[]) => emit('update:range', val)
})
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.card-header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.card-header-right {
  display: flex;
  align-items: center;
}
.header-icon-wrap {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.inport-icon-wrap {
  background: linear-gradient(135deg, var(--chart-in), var(--chart-in-soft));
  color: #fff;
}
.outbound-icon-wrap {
  background: linear-gradient(135deg, var(--chart-out), var(--chart-out-soft));
  color: #fff;
}
.header-icon {
  font-size: 18px;
}
.header-text-group {
  display: flex;
  flex-direction: column;
}
.header-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-primary);
}
.header-subtitle {
  font-size: 12px;
  color: var(--text-secondary);
}
</style>
