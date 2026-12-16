<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">进销备品备件分析</h1>
      <p class="page-header-desc">按时间段统计入库与出库的备品备件明细</p>
    </div>

    <!-- 入库备品备件分析 -->
    <el-card class="chart-card animate-fade-in-up delay-100">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="inportType"
          v-model:range="inportDateRange"
          title="入库备品备件统计"
          subtitle="选择时间段查看入库备品备件明细"
          icon-class="inport-icon-wrap"
          @change="loadInportData"
        >
          <template #icon><Download /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="inportChartRef" class="chart-container"></div>
      <el-alert
        v-if="inportTotalCount > inportAllData.length"
        class="goods-table-tip"
        type="info"
        :closable="false"
        show-icon
        :title="`共 ${inportTotalCount} 个商品，仅展示金额前 ${inportAllData.length} 名`"
      />
      <el-table :data="inportPageData" stripe class="goods-table" v-loading="inportLoading">
        <el-table-column prop="goodsname" label="备品备件名称" min-width="180" />
        <el-table-column prop="totalNumber" label="数量" width="120" align="center" />
        <el-table-column prop="price" label="单价(元)" width="140" align="center">
          <template #default="{ row }">
            {{ formatPrice(row.price) }}
          </template>
        </el-table-column>
        <el-table-column prop="totalAmount" label="总金额(元)" width="160" align="right">
          <template #default="{ row }">
            <span class="amount-text">¥{{ formatPrice(row.totalAmount) }}</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        class="table-pagination"
        v-model:current-page="inportPage"
        v-model:page-size="inportPageSize"
        :page-sizes="[10, 20, 50]"
        :total="inportAllData.length"
        layout="total, sizes, prev, pager, next"
        @size-change="inportPage = 1"
      />
    </el-card>

    <!-- 出库备品备件分析 -->
    <el-card class="chart-card animate-fade-in-up delay-200">
      <template #header>
        <ChartRangeCardHeader
          v-model:type="outboundType"
          v-model:range="outboundDateRange"
          title="出库备品备件统计"
          subtitle="选择时间段查看出库备品备件明细"
          icon-class="outbound-icon-wrap"
          @change="loadOutboundData"
        >
          <template #icon><ShoppingCart /></template>
        </ChartRangeCardHeader>
      </template>
      <div ref="outboundChartRef" class="chart-container"></div>
      <el-alert
        v-if="outboundTotalCount > outboundAllData.length"
        class="goods-table-tip"
        type="info"
        :closable="false"
        show-icon
        :title="`共 ${outboundTotalCount} 个商品，仅展示金额前 ${outboundAllData.length} 名`"
      />
      <el-table :data="outboundPageData" stripe class="goods-table" v-loading="outboundLoading">
        <el-table-column prop="goodsname" label="备品备件名称" min-width="180" />
        <el-table-column prop="totalNumber" label="数量" width="120" align="center" />
        <el-table-column prop="price" label="单价(元)" width="140" align="center">
          <template #default="{ row }">
            {{ formatPrice(row.price) }}
          </template>
        </el-table-column>
        <el-table-column prop="totalAmount" label="总金额(元)" width="160" align="right">
          <template #default="{ row }">
            <span class="amount-text">¥{{ formatPrice(row.totalAmount) }}</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        class="table-pagination"
        v-model:current-page="outboundPage"
        v-model:page-size="outboundPageSize"
        :page-sizes="[10, 20, 50]"
        :total="outboundAllData.length"
        layout="total, sizes, prev, pager, next"
        @size-change="outboundPage = 1"
      />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, nextTick } from 'vue'
import { useECharts, buildBarOption, CHART_COLORS } from '@/composables/useECharts'
import { inportGoodsAnalysis, outboundGoodsAnalysis } from '@/api/report'
import ChartRangeCardHeader from '@/components/ChartRangeCardHeader.vue'
import { getDateRange } from '@/utils/dateRange'

// 使用 useECharts composable
const { chartRef: inportChartRef, setOption: setInportOption, showLoading: showInportLoading, hideLoading: hideInportLoading } = useECharts()
const { chartRef: outboundChartRef, setOption: setOutboundOption, showLoading: showOutboundLoading, hideLoading: hideOutboundLoading } = useECharts()

const inportType = ref('month')
const outboundType = ref('month')
const inportDateRange = ref<string[]>([])
const outboundDateRange = ref<string[]>([])
const inportAllData = ref<any[]>([])
const outboundAllData = ref<any[]>([])
// v1.8.37（复查 L6）：后端已 TOP N 截断（默认 500），真实商品总数由 count 字段承载，
// 用于「仅展示金额前 N 名」的提示。
const inportTotalCount = ref(0)
const outboundTotalCount = ref(0)
const inportLoading = ref(false)
const outboundLoading = ref(false)

const inportPage = ref(1)
const inportPageSize = ref(10)
const outboundPage = ref(1)
const outboundPageSize = ref(10)

const inportPageData = computed(() => {
  const start = (inportPage.value - 1) * inportPageSize.value
  return inportAllData.value.slice(start, start + inportPageSize.value)
})

const outboundPageData = computed(() => {
  const start = (outboundPage.value - 1) * outboundPageSize.value
  return outboundAllData.value.slice(start, start + outboundPageSize.value)
})

const formatPrice = (val: any) => {
  const num = Number(val)
  return isNaN(num) ? '0.0000' : num.toFixed(4)
}

const loadInportData = async () => {
  if (!inportDateRange.value || inportDateRange.value.length < 2) return
  inportLoading.value = true
  showInportLoading()
  try {
    const res: any = await inportGoodsAnalysis(inportType.value, inportDateRange.value[0], inportDateRange.value[1])
    const data = res.data || []
    inportAllData.value = data
    inportTotalCount.value = Number(res.count) || data.length
    inportPage.value = 1
    const top10 = data.slice(0, 10)
    setInportOption(buildBarOption(
      '入库金额',
      top10.map((d: any) => d.goodsname || '未知'),
      top10.map((d: any) => Number(d.totalAmount) || 0),
      CHART_COLORS.in
    ))
  } catch {
    inportAllData.value = []
    inportTotalCount.value = 0
    setInportOption(buildBarOption('入库金额', [], [], CHART_COLORS.in))
  } finally {
    inportLoading.value = false
    hideInportLoading()
  }
}

const loadOutboundData = async () => {
  if (!outboundDateRange.value || outboundDateRange.value.length < 2) return
  outboundLoading.value = true
  showOutboundLoading()
  try {
    const res: any = await outboundGoodsAnalysis(outboundType.value, outboundDateRange.value[0], outboundDateRange.value[1])
    const data = res.data || []
    outboundAllData.value = data
    outboundTotalCount.value = Number(res.count) || data.length
    outboundPage.value = 1
    const top10 = data.slice(0, 10)
    setOutboundOption(buildBarOption(
      '出库金额',
      top10.map((d: any) => d.goodsname || '未知'),
      top10.map((d: any) => Number(d.totalAmount) || 0),
      CHART_COLORS.out
    ))
  } catch {
    outboundAllData.value = []
    outboundTotalCount.value = 0
    setOutboundOption(buildBarOption('出库金额', [], [], CHART_COLORS.out))
  } finally {
    outboundLoading.value = false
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
  height: 320px;
}
.goods-table {
  margin-top: 16px;
}
.goods-table-tip {
  margin-top: 12px;
}
.amount-text {
  font-weight: 600;
  color: var(--warning-color);
}
.table-pagination {
  margin-top: 12px;
  display: flex;
  justify-content: flex-end;
}
</style>
