<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">月度金额汇总</h1>
      <p class="page-header-desc">按月对比入库、出库与库存金额走势</p>
    </div>
    <el-card class="chart-card">
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span style="font-weight: 600;">年度/月度金额趋势（柱状图 + 折线图）</span>
          <div>
            <el-select v-model="selectedYear" placeholder="选择年度" clearable style="width: 120px; margin-right: 12px;">
              <el-option v-for="y in yearOptions" :key="y" :label="y + '年'" :value="y" />
            </el-select>
            <el-button type="primary" @click="loadData">查询</el-button>
          </div>
        </div>
      </template>
      <div ref="chartRef" class="chart-container"></div>
    </el-card>

    <el-card style="margin-top: 16px;">
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span style="font-weight: 600;">年度月份金额汇总</span>
          <el-button type="success" plain :loading="exporting" @click="handleExport">
            <el-icon><Download /></el-icon> 导出 Excel
          </el-button>
        </div>
      </template>
      <el-row :gutter="16" style="margin-bottom: 16px;">
        <el-col :span="8">
          <el-statistic title="入库总金额" :value="summary.totalPurchase" :precision="3" prefix="¥" />
        </el-col>
        <el-col :span="8">
          <el-statistic title="出库总金额" :value="summary.totalOutbound" :precision="3" prefix="¥" />
        </el-col>
          <el-col :span="8">
            <el-statistic title="库存金额（月末在库）" :value="summary.totalInventory" :precision="2" prefix="¥" />
          </el-col>
      </el-row>
      <el-table :data="tableData" v-loading="loading" stripe show-summary :summary-method="getSummary"
                :row-class-name="rowClassName">
        <el-table-column prop="yearMonth" label="年月" width="100" align="center" />
        <el-table-column prop="purchaseAmount" label="入库金额" width="140" align="right">
          <template #default="{ row }">{{ Number(row.purchaseAmount).toFixed(3) }}</template>
        </el-table-column>
        <el-table-column prop="outboundAmount" label="出库金额" width="140" align="right">
          <template #default="{ row }">{{ Number(row.outboundAmount).toFixed(3) }}</template>
        </el-table-column>
        <el-table-column label="库存金额" width="140" align="right">
          <template #default="{ row }">{{ Number(row.inventoryAmount || 0).toFixed(2) }}</template>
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
import { exportMonthlySummary } from '@/api/report'
import type { MonthlySummaryExportParams, MonthlySummaryRow, MonthlySummaryResponse, MonthlySummaryMethodParam } from '@/types/report'
import { downloadExcelBlob, excelDateTag } from '@/utils/download'
import { useECharts, buildComboOption, CHART_COLORS } from '@/composables/useECharts'

const { chartRef, setOption, showLoading, hideLoading } = useECharts()

const loading = ref(false)
const tableData = ref<MonthlySummaryRow[]>([])
const summary = ref({ totalPurchase: 0, totalOutbound: 0, totalInventory: 0 })
const selectedYear = ref<string>('')
const yearOptions = ref<string[]>([])

const loadData = async () => {
  loading.value = true
  showLoading()
  try {
    const params: MonthlySummaryExportParams = {}
    if (selectedYear.value) params.year = selectedYear.value
    // 拦截器直接返回业务体而非 AxiosResponse，故此处做一次显式窄化（无 any）
    const res = await request.get('/report/monthlySummary', { params }) as unknown as MonthlySummaryResponse
    tableData.value = res.data || []
    summary.value = { totalPurchase: res.totalPurchase || 0, totalOutbound: res.totalOutbound || 0, totalInventory: res.totalInventory || 0 }
    // 提取年份选项（排除期初行）
    const years = new Set(tableData.value.filter((r) => r.yearMonth !== '期初').map((r) => r.year))
    yearOptions.value = Array.from(years).sort()

    // 渲染组合图：入库/出库金额（柱状）+ 库存金额（折线）——期初行不参与趋势图
    const monthlyRows = tableData.value.filter((r) => r.yearMonth !== '期初')
    const labels = monthlyRows.map((r) => r.yearMonth)
    const purchaseData = monthlyRows.map((r) => Number(r.purchaseAmount) || 0)
    const outboundData = monthlyRows.map((r) => Number(r.outboundAmount) || 0)
    const stockData = monthlyRows.map((r) => Number(r.inventoryAmount) || 0)
    setOption(buildComboOption(labels, [
      { name: '入库金额', type: 'bar', data: purchaseData, color: CHART_COLORS.in },
      { name: '出库金额', type: 'bar', data: outboundData, color: CHART_COLORS.out },
      { name: '库存金额', type: 'line', data: stockData, color: CHART_COLORS.stock, areaStyle: true }
    ]))
  } catch {
    tableData.value = []
    setOption(buildComboOption([], []))
  } finally {
    loading.value = false
    hideLoading()
  }
}

const getSummary = (param: MonthlySummaryMethodParam) => {
  const { columns, data } = param
  const sums: string[] = []
  columns.forEach((col, index: number) => {
    if (index === 0) { sums[index] = '合计'; return }
    const prop = col.property
    if (prop === 'purchaseAmount' || prop === 'outboundAmount') {
      const total = data.reduce((sum: number, row) => sum + Number(row[prop] || 0), 0)
      sums[index] = total.toFixed(3)
    } else if (index === 3) {
      // 库存金额是逐月累计值，合计=月末在库价值（等于 totalInventory），不能简单求和
      sums[index] = Number(summary.value.totalInventory || 0).toFixed(2)
    } else {
      sums[index] = ''
    }
  })
  return sums
}

// 期初行突出显示
const rowClassName = ({ row }: { row: MonthlySummaryRow }) => (row.yearMonth === '期初' ? 'opening-row' : '')

// v1.8.57：按当前年度筛选导出同一张二维表（含合计行）
const exporting = ref(false)
const handleExport = async () => {
  if (exporting.value) return
  exporting.value = true
  try {
    const params: MonthlySummaryExportParams = {}
    if (selectedYear.value) params.year = selectedYear.value
    const blob = await exportMonthlySummary(params) as unknown as Blob
    const tag = selectedYear.value ? `${selectedYear.value}年` : '全部年份'
    downloadExcelBlob(blob, `月度金额汇总_${tag}_${excelDateTag()}.xlsx`)
    ElMessage.success('已导出月度金额汇总')
  } catch (e: unknown) {
    ElMessage.error((e as { message?: string } | null)?.message || '导出失败，请重试')
  } finally {
    exporting.value = false
  }
}

onMounted(() => loadData())
</script>

<style scoped>
.chart-container {
  width: 100%;
  height: 420px;
}
</style>
<style>
/* 期初行突出显示（el-table 行类名需全局样式） */
.el-table .opening-row {
  --el-table-tr-bg-color: #fdf6ec;
  font-weight: 600;
}
</style>
