<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">报表管理</h1>
      <p class="page-header-desc">入库与出库数据分析</p>
    </div>

    <el-card class="chart-card animate-fade-in-up delay-100">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="inportType"
          v-model:range="inportDateRange"
          title="进销金额分析"
          subtitle="按时间段统计入库金额"
          icon-class="inport-icon-wrap"
          @change="loadInportData"
        >
          <template #icon><Download /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="inportChartRef" class="chart-container"></div>
    </el-card>

    <el-card class="chart-card animate-fade-in-up delay-200">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="outboundType"
          v-model:range="outboundDateRange"
          title="出库分析"
          subtitle="按时间段统计出库金额"
          icon-class="outbound-icon-wrap"
          @change="loadOutboundData"
        >
          <template #icon><ShoppingCart /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="outboundChartRef" class="chart-container"></div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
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

const loadInportData = async () => {
  if (!inportDateRange.value || inportDateRange.value.length < 2) return
  showInportLoading()
  try {
    const res: any = await inportAnalysis(inportType.value, inportDateRange.value[0], inportDateRange.value[1])
    // v1.7.3：后端对非法日期返回 error 字段（原先静默空图，用户分不清"没数据"和"日期写错"）
    if (res?.error) ElMessage.warning(res.error)
    setInportOption(buildBarOption('入库金额', res.labels || [], res.values || [], CHART_COLORS.in))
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
    if (res?.error) ElMessage.warning(res.error)
    setOutboundOption(buildBarOption('出库金额', res.labels || [], res.values || [], CHART_COLORS.out))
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
  height: 360px;
}
</style>
