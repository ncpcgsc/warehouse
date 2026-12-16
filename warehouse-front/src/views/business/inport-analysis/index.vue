<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">进销金额分析</h1>
      <p class="page-header-desc">按时间段统计入库与出库金额</p>
    </div>

    <el-card class="chart-card animate-fade-in-up delay-100">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="inportType"
          v-model:range="inportDateRange"
          title="入库金额统计"
          subtitle="选择时间段查看入库趋势"
          icon-class="inport-icon-wrap"
          @change="loadInportData"
        >
          <template #icon><Download /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="inportChartRef" class="chart-container"></div>
      <el-table :data="inportRows" stripe class="amount-table" v-loading="inportLoading">
        <el-table-column prop="label" label="时间段" min-width="140" />
        <el-table-column prop="amount" label="入库金额(元)" width="180" align="right">
          <template #default="{ row }">
            <span class="amount-text">¥{{ formatAmount(row.amount) }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card class="chart-card animate-fade-in-up delay-200">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="outboundType"
          v-model:range="outboundDateRange"
          title="出库金额统计"
          subtitle="选择时间段查看出库趋势"
          icon-class="outbound-icon-wrap"
          @change="loadOutboundData"
        >
          <template #icon><ShoppingCart /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="outboundChartRef" class="chart-container"></div>
      <el-table :data="outboundRows" stripe class="amount-table" v-loading="outboundLoading">
        <el-table-column prop="label" label="时间段" min-width="140" />
        <el-table-column prop="amount" label="出库金额(元)" width="180" align="right">
          <template #default="{ row }">
            <span class="amount-text">¥{{ formatAmount(row.amount) }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, nextTick } from 'vue'
import { useECharts, buildBarOption, CHART_COLORS } from '@/composables/useECharts'
import { inportAnalysis, outboundAnalysis } from '@/api/report'
import ChartRangeCardHeader from '@/components/ChartRangeCardHeader.vue'
import { getDateRange } from '@/utils/dateRange'

// 使用 useECharts composable
const { chartRef: inportChartRef, setOption: setInportOption, showLoading: showInportLoading, hideLoading: hideInportLoading } = useECharts()
const { chartRef: outboundChartRef, setOption: setOutboundOption, showLoading: showOutboundLoading, hideLoading: hideOutboundLoading } = useECharts()

const inportType = ref('month')
const outboundType = ref('month')
const inportDateRange = ref<string[]>([])
const outboundDateRange = ref<string[]>([])
const inportRows = ref<any[]>([])
const outboundRows = ref<any[]>([])
const inportLoading = ref(false)
const outboundLoading = ref(false)

const formatAmount = (val: any) => {
  const num = Number(val)
  return isNaN(num) ? '0.0000' : num.toFixed(2)
}

const loadInportData = async () => {
  if (!inportDateRange.value || inportDateRange.value.length < 2) return
  showInportLoading()
  try {
    const res: any = await inportAnalysis(inportType.value, inportDateRange.value[0], inportDateRange.value[1])
    setInportOption(buildBarOption('入库金额', res.labels || [], res.values || [], CHART_COLORS.in))
    const labels: string[] = res.labels || []
    const values: number[] = res.values || []
    inportRows.value = labels.map((l: string, i: number) => ({ label: l, amount: values[i] || 0 }))
  } catch {
    setInportOption(buildBarOption('入库金额', [], [], CHART_COLORS.in))
  } finally {
    hideInportLoading()
  }
}

const loadOutboundData = async () => {
  if (!outboundDateRange.value || outboundDateRange.value.length < 2) return
  showOutboundLoading()
  try {
    const res: any = await outboundAnalysis(outboundType.value, outboundDateRange.value[0], outboundDateRange.value[1])
    setOutboundOption(buildBarOption('出库金额', res.labels || [], res.values || [], CHART_COLORS.out))
    const labels: string[] = res.labels || []
    const values: number[] = res.values || []
    outboundRows.value = labels.map((l: string, i: number) => ({ label: l, amount: values[i] || 0 }))
  } catch {
    setOutboundOption(buildBarOption('出库金额', [], [], CHART_COLORS.out))
  } finally {
    hideOutboundLoading()
  }
}

onMounted(async () => {
  await nextTick()
  const inportRange = getDateRange(inportType.value)
  inportDateRange.value = [inportRange.startDate, inportRange.endDate]
  const outboundRange = getDateRange(outboundType.value)
  outboundDateRange.value = [outboundRange.startDate, outboundRange.endDate]
  loadInportData()
  loadOutboundData()
})
</script>

<style scoped>
.chart-container {
  width: 100%;
  height: 400px;
}
.amount-table {
  margin-top: 16px;
}
.amount-text {
  font-weight: 600;
  color: var(--warning-color);
}
</style>
