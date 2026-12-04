<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">报表管理</h1>
      <p class="page-header-desc">入库与出库数据分析</p>
    </div>

    <el-card class="chart-card animate-fade-in-up delay-100">
      <template #header>
        <div class="card-header">
          <div class="card-header-left">
            <div class="header-icon-wrap inport-icon-wrap">
              <el-icon class="header-icon"><Download /></el-icon>
            </div>
            <div class="header-text-group">
              <span class="header-title">进销金额分析</span>
              <span class="header-subtitle">按时间段统计入库金额</span>
            </div>
          </div>
          <div class="card-header-right">
            <el-radio-group v-model="inportType" size="small" @change="onInportTypeChange">
              <el-radio-button value="today">今天</el-radio-button>
              <el-radio-button value="yesterday">昨天</el-radio-button>
              <el-radio-button value="week">本周</el-radio-button>
              <el-radio-button value="month">本月</el-radio-button>
              <el-radio-button value="quarter">本季</el-radio-button>
              <el-radio-button value="year">本年</el-radio-button>
              <el-radio-button value="custom">自定义</el-radio-button>
            </el-radio-group>
            <el-date-picker
              v-model="inportDateRange"
              type="daterange"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              size="small"
              value-format="YYYY-MM-DD"
              :disabled="inportType !== 'custom'"
              @change="loadInportData"
              style="margin-left: 8px;"
            />
          </div>
        </div>
      </template>
      <div ref="inportChartRef" class="chart-container"></div>
    </el-card>

    <el-card class="chart-card animate-fade-in-up delay-200">
      <template #header>
        <div class="card-header">
          <div class="card-header-left">
            <div class="header-icon-wrap outbound-icon-wrap">
              <el-icon class="header-icon"><ShoppingCart /></el-icon>
            </div>
            <div class="header-text-group">
              <span class="header-title">出库分析</span>
              <span class="header-subtitle">按时间段统计出库金额</span>
            </div>
          </div>
          <div class="card-header-right">
            <el-radio-group v-model="outboundType" size="small" @change="onOutboundTypeChange">
              <el-radio-button value="today">今天</el-radio-button>
              <el-radio-button value="yesterday">昨天</el-radio-button>
              <el-radio-button value="week">本周</el-radio-button>
              <el-radio-button value="month">本月</el-radio-button>
              <el-radio-button value="quarter">本季</el-radio-button>
              <el-radio-button value="year">本年</el-radio-button>
              <el-radio-button value="custom">自定义</el-radio-button>
            </el-radio-group>
            <el-date-picker
              v-model="outboundDateRange"
              type="daterange"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              size="small"
              value-format="YYYY-MM-DD"
              :disabled="outboundType !== 'custom'"
              @change="loadOutboundData"
              style="margin-left: 8px;"
            />
          </div>
        </div>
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
import { getDateRange } from '@/utils/dateRange'

// 使用 useECharts composable
const { chartRef: inportChartRef, setOption: setInportOption, showLoading: showInportLoading, hideLoading: hideInportLoading } = useECharts()
const { chartRef: outboundChartRef, setOption: setOutboundOption, showLoading: showOutboundLoading, hideLoading: hideOutboundLoading } = useECharts()

const inportType = ref('month')
const outboundType = ref('month')
const inportDateRange = ref<string[]>([])
const outboundDateRange = ref<string[]>([])

const onInportTypeChange = (val: string) => {
  if (val !== 'custom') {
    const range = getDateRange(val)
    inportDateRange.value = [range.startDate, range.endDate]
    loadInportData()
  }
}
const onOutboundTypeChange = (val: string) => {
  if (val !== 'custom') {
    const range = getDateRange(val)
    outboundDateRange.value = [range.startDate, range.endDate]
    loadOutboundData()
  }
}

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
  color: #1e293b;
}
.header-subtitle {
  font-size: 12px;
  color: #94a3b8;
}
.chart-container {
  width: 100%;
  height: 360px;
}
</style>
