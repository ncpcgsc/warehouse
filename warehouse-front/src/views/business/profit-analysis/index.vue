<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">库存情况分析</h1>
      <p class="page-header-desc">当前在库价值、入库与出库走势一览</p>
    </div>

    <el-card class="chart-card animate-fade-in-up delay-100">
      <template #header>
        <div class="card-header">
          <div class="card-header-left">
            <div class="header-icon-wrap profit-icon-wrap">
              <el-icon class="header-icon"><TrendCharts /></el-icon>
            </div>
            <div class="header-text-group">
              <span class="header-title">入库 / 出库走势</span>
              <span class="header-subtitle">出库额 - 入库额 = 净流量</span>
            </div>
          </div>
          <div class="card-header-right">
            <el-radio-group v-model="queryType" size="small" @change="onTypeChange">
              <el-radio-button value="today">今天</el-radio-button>
              <el-radio-button value="yesterday">昨天</el-radio-button>
              <el-radio-button value="week">本周</el-radio-button>
              <el-radio-button value="month">本月</el-radio-button>
              <el-radio-button value="quarter">本季</el-radio-button>
              <el-radio-button value="year">本年</el-radio-button>
              <el-radio-button value="custom">自定义</el-radio-button>
            </el-radio-group>
            <el-date-picker
              v-model="dateRange"
              type="daterange"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              size="small"
              value-format="YYYY-MM-DD"
              :disabled="queryType !== 'custom'"
              @change="loadData"
              style="margin-left: 8px;"
            />
          </div>
        </div>
      </template>

      <!-- 汇总卡片 -->
      <div class="summary-row">
        <div class="summary-item">
          <span class="summary-label">当前库存总额</span>
          <span class="summary-value stock">¥{{ formatMoney(currentStockTotal) }}</span>
        </div>
        <div class="summary-item">
          <span class="summary-label">库存种类数</span>
          <span class="summary-value">{{ goodsCount }}</span>
        </div>
        <div class="summary-item">
          <span class="summary-label">总入库额</span>
          <span class="summary-value inport">¥{{ formatMoney(totalInport) }}</span>
        </div>
        <div class="summary-item">
          <span class="summary-label">总出库额</span>
          <span class="summary-value outbound">¥{{ formatMoney(totalOutbound) }}</span>
        </div>
        <div class="summary-item">
          <span class="summary-label">净流量(出库-入库)</span>
          <span class="summary-value" :class="totalProfit >= 0 ? 'profit' : 'loss'">¥{{ formatMoney(totalProfit) }}</span>
        </div>
      </div>

      <div ref="chartRef" class="chart-container"></div>
    </el-card>

    <el-card class="chart-card" style="margin-top: 20px;">
      <template #header>
        <span style="font-weight: 600;">当前库存明细（在库价值）</span>
      </template>
      <el-table :data="stockList" stripe max-height="420" v-loading="loading">
        <el-table-column prop="goodsname" label="备品备件名称" min-width="160" show-overflow-tooltip />
        <el-table-column prop="productcode" label="产品编码" min-width="150" show-overflow-tooltip />
        <el-table-column prop="size" label="规格型号" width="120" />
        <el-table-column prop="goodspackage" label="单位" width="70" align="center" />
        <el-table-column prop="number" label="库存数量" width="110" align="right" sortable>
          <template #default="{ row }">{{ Number(row.number || 0).toFixed(4) }}</template>
        </el-table-column>
        <el-table-column prop="price" label="单价(¥)" width="110" align="right" sortable>
          <template #default="{ row }">{{ Number(row.price || 0).toFixed(4) }}</template>
        </el-table-column>
        <el-table-column prop="stockValue" label="库存金额(¥)" width="140" align="right" sortable>
          <template #default="{ row }">
            <span class="amount-text">¥{{ Number(row.stockValue || 0).toFixed(2) }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, nextTick } from 'vue'
import { useECharts, buildComboOption, CHART_COLORS } from '@/composables/useECharts'
import { profitAnalysis, inventoryReport } from '@/api/report'
import { getDateRange } from '@/utils/dateRange'

// 使用 useECharts composable
const { chartRef, setOption, showLoading, hideLoading } = useECharts()

const queryType = ref('month')
const dateRange = ref<string[]>([])
const loading = ref(false)

const outboundData = ref<number[]>([])
const inportData = ref<number[]>([])
const profitData = ref<number[]>([])

const currentStockTotal = ref(0)
const goodsCount = ref(0)
const stockList = ref<any[]>([])

const totalOutbound = computed(() => outboundData.value.reduce((a, b) => a + b, 0))
const totalInport = computed(() => inportData.value.reduce((a, b) => a + b, 0))
const totalProfit = computed(() => totalOutbound.value - totalInport.value)

const formatMoney = (val: number) => val.toFixed(2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')

// 加载当前在库价值与种类数
const loadStock = async () => {
  try {
    const res: any = await inventoryReport()
    const list: any[] = res.data || []
    stockList.value = list
    currentStockTotal.value = list.reduce((s: number, r: any) => s + Number(r.stockValue || 0), 0)
    goodsCount.value = res.count != null ? res.count : list.length
  } catch {
    currentStockTotal.value = 0
    goodsCount.value = 0
  }
}

const onTypeChange = (val: string) => {
  if (val !== 'custom') {
    const range = getDateRange(val)
    dateRange.value = [range.startDate, range.endDate]
    loadData()
  }
}

const loadData = async () => {
  if (!dateRange.value || dateRange.value.length < 2) return
  loading.value = true
  showLoading()
  try {
    const res: any = await profitAnalysis(queryType.value, dateRange.value[0], dateRange.value[1])
    const labels = res.labels || []
    inportData.value = res.inportValues || []
    outboundData.value = res.outboundValues || []
    profitData.value = res.profitValues || []
    setOption(buildComboOption(labels, [
      { name: '入库额', type: 'bar', data: inportData.value, color: CHART_COLORS.in },
      { name: '出库额', type: 'bar', data: outboundData.value, color: CHART_COLORS.out },
      { name: '净流量', type: 'line', data: profitData.value, color: CHART_COLORS.stock, areaStyle: true }
    ]))
  } catch {
    inportData.value = []
    outboundData.value = []
    profitData.value = []
    setOption(buildComboOption([], []))
  } finally {
    loading.value = false
    hideLoading()
  }
}

onMounted(async () => {
  await nextTick()
  const range = getDateRange(queryType.value)
  dateRange.value = [range.startDate, range.endDate]
  loadStock()
  loadData()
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
.profit-icon-wrap {
  background: linear-gradient(135deg, var(--chart-stock), var(--chart-stock-soft));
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
.summary-row {
  display: flex;
  gap: 24px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.summary-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 20px;
  background: var(--bg-secondary);
  border-radius: var(--border-radius-md);
  min-width: 140px;
}
.summary-label {
  font-size: 12px;
  color: var(--text-secondary);
}
.summary-value {
  font-size: 20px;
  font-weight: 700;
}
.summary-value.stock {
  color: var(--chart-stock);
}
.summary-value.outbound {
  color: var(--chart-out);
}
.summary-value.inport {
  color: var(--chart-in);
}
.summary-value.profit {
  color: var(--chart-ok);
}
.summary-value.loss {
  color: var(--chart-danger);
}
.chart-container {
  width: 100%;
  height: 400px;
}
.amount-text {
  font-weight: 600;
  color: var(--chart-stock);
}
</style>
