<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">供应商采购汇总</h1>
      <p class="page-header-desc">按供应商统计月度采购金额与占比</p>
    </div>
    <el-card class="chart-card">
      <template #header>
        <span style="font-weight: 600;">供应商采购金额趋势（按月）</span>
      </template>
      <div ref="chartRef" class="chart-container"></div>
    </el-card>

    <el-card>
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span style="font-weight: 600;">供应商采购汇总（按年度 / 月度）</span>
          <div>
            <el-select v-model="selectedYear" placeholder="选择年度" style="width: 120px; margin-right: 12px;">
              <el-option v-for="y in yearOptions" :key="y" :label="y + '年'" :value="y" />
            </el-select>
            <el-select v-model="selectedMonth" placeholder="全部月份" clearable style="width: 120px; margin-right: 12px;">
              <el-option v-for="m in 12" :key="m" :label="m + '月'" :value="String(m).padStart(2, '0')" />
            </el-select>
            <el-button type="primary" @click="loadData">查询</el-button>
            <el-button type="success" plain :loading="exporting" @click="handleExport">
              <el-icon><Download /></el-icon> 导出 Excel
            </el-button>
          </div>
        </div>
      </template>
      <el-table :data="rows" v-loading="loading" stripe border show-summary :summary-method="getSummary">
        <el-table-column prop="name" label="供应商" min-width="160" fixed />
        <el-table-column v-for="m in 12" :key="m" :label="m + '月'" align="right" width="100">
          <template #default="{ row }">{{ Number(row.monthly[m - 1] || 0).toFixed(3) }}</template>
        </el-table-column>
        <el-table-column prop="totalAmount" label="合计金额" width="140" align="right" fixed="right">
          <template #default="{ row }">{{ Number(row.totalAmount).toFixed(3) }}</template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Download } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { exportProviderPurchaseSummary } from '@/api/report'
import type { PivotExportParams, PivotSummaryRow, PivotSummaryResponse, PivotSummaryMethodParam } from '@/types/report'
import { downloadExcelBlob, excelDateTag } from '@/utils/download'
import { useECharts, buildBarOption, CHART_COLORS } from '@/composables/useECharts'

const { chartRef, setOption, showLoading, hideLoading } = useECharts()

const loading = ref(false)
const rows = ref<PivotSummaryRow[]>([])
const selectedYear = ref<string>(String(new Date().getFullYear()))
const selectedMonth = ref<string>('')
const yearOptions = ref<string[]>([])

const buildYearOptions = () => {
  const cur = new Date().getFullYear()
  const opts: string[] = []
  for (let y = cur - 5; y <= cur + 1; y++) opts.push(String(y))
  yearOptions.value = opts
}

const renderChart = () => {
  const labels: string[] = []
  for (let m = 1; m <= 12; m++) labels.push(m + '月')
  const monthlyTotals = new Array<number>(12).fill(0)
  rows.value.forEach((row) => {
    for (let m = 0; m < 12; m++) {
      monthlyTotals[m] += Number(row.monthly[m] || 0)
    }
  })
  setOption(buildBarOption('月度采购金额', labels, monthlyTotals, CHART_COLORS.in))
}

const loadData = async () => {
  loading.value = true
  showLoading()
  try {
    const params: PivotExportParams = { year: selectedYear.value }
    if (selectedMonth.value) params.month = selectedMonth.value
    // 拦截器直接返回业务体而非 AxiosResponse，故此处做一次显式窄化（无 any）
    const res = await request.get('/report/providerPurchaseSummary', { params }) as unknown as PivotSummaryResponse
    rows.value = res.rows || []
    renderChart()
  } catch {
    rows.value = []
    setOption(buildBarOption('月度采购金额', [], [], CHART_COLORS.in))
  } finally {
    loading.value = false
    hideLoading()
  }
}

const getSummary = (param: PivotSummaryMethodParam) => {
  const { columns, data } = param
  const sums: string[] = []
  columns.forEach((_col, index: number) => {
    if (index === 0) { sums[index] = '合计'; return }
    if (index <= 12) {
      const total = data.reduce((s: number, row) => s + Number(row.monthly[index - 1] || 0), 0)
      sums[index] = total.toFixed(3)
    } else if (index === 13) {
      const total = data.reduce((s: number, row) => s + Number(row.totalAmount || 0), 0)
      sums[index] = total.toFixed(3)
    } else {
      sums[index] = ''
    }
  })
  return sums
}

// v1.8.57：导出与页面查询同参数（year/month），后端按同一区间口径生成 12 个月透视表
const exporting = ref(false)
const handleExport = async () => {
  if (exporting.value) return
  exporting.value = true
  try {
    const params: PivotExportParams = { year: selectedYear.value }
    if (selectedMonth.value) params.month = selectedMonth.value
    const blob = await exportProviderPurchaseSummary(params) as unknown as Blob
    const tag = `${selectedYear.value}年${selectedMonth.value ? selectedMonth.value + '月' : '全年'}`
    downloadExcelBlob(blob, `供应商采购汇总_${tag}_${excelDateTag()}.xlsx`)
    ElMessage.success('已导出供应商采购汇总')
  } catch (e: unknown) {
    ElMessage.error((e as { message?: string } | null)?.message || '导出失败，请重试')
  } finally {
    exporting.value = false
  }
}

onMounted(() => { buildYearOptions(); loadData() })
</script>

<style scoped>
.chart-container {
  width: 100%;
  height: 360px;
}
</style>
