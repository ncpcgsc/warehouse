<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">统一万能查询</h1>
      <p class="page-header-desc">按时间、部门、备件等多条件组合查询出入库单据</p>
    </div>
    <el-card class="chart-card">
      <template #header>
        <span style="font-weight: 600;">入库 / 出库 金额构成</span>
      </template>
      <div ref="chartRef" class="chart-container"></div>
    </el-card>

    <el-card>
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span style="font-weight: 600;">入库 / 出库 统一万能查询</span>
          <span style="font-size: 12px; color: var(--text-secondary, #909399);">
            按商品 / 供应商 / 领用部门 / 日期 / 类型 多条件组合查询
          </span>
        </div>
      </template>

      <!-- 查询条件 -->
      <el-form :model="searchForm" inline class="query-form">
        <el-form-item label="商品">
          <el-select v-model="searchForm.goodsid" placeholder="全部商品" filterable clearable style="width: 180px;">
            <el-option v-for="g in goodsOptions" :key="g.id" :label="g.goodsname" :value="g.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="供应商">
          <el-select v-model="searchForm.providerid" placeholder="全部供应商" filterable clearable style="width: 180px;">
            <el-option v-for="p in providerOptions" :key="p.id" :label="p.providername" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="领用部门">
          <el-select v-model="searchForm.customerid" placeholder="全部部门" filterable clearable style="width: 180px;">
            <el-option v-for="c in customerOptions" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="searchForm.type" placeholder="全部" clearable style="width: 120px;">
            <el-option label="全部" value="" />
            <el-option label="仅入库" value="in" />
            <el-option label="仅出库" value="out" />
          </el-select>
        </el-form-item>
        <el-form-item label="日期范围">
          <el-date-picker
            v-model="searchForm.dateRange"
            type="daterange"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            value-format="YYYY-MM-DD"
            style="width: 240px;"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleQuery">查询</el-button>
          <el-button :icon="RefreshLeft" @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>

      <!-- 统计概览 -->
      <el-row :gutter="16" class="stat-row">
        <el-col :span="6">
          <el-statistic title="总笔数" :value="total" />
        </el-col>
        <el-col :span="6">
          <el-statistic title="入库笔数（本页）" :value="inCount" />
        </el-col>
        <el-col :span="6">
          <el-statistic title="出库笔数（本页）" :value="outCount" />
        </el-col>
        <el-col :span="6">
          <el-statistic title="金额合计（本页）" :value="pageAmount" :precision="3" prefix="¥" />
        </el-col>
      </el-row>

      <!-- 流水表格 -->
      <el-table
        :data="tableData"
        v-loading="loading"
        stripe
        border
        show-summary
        :summary-method="getSummary"
        style="margin-top: 8px;"
      >
        <el-table-column prop="type" label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.type === '入库'" type="success" effect="light">入库</el-tag>
            <el-tag v-else type="warning" effect="light">出库</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="billId" label="单据编号" width="100" align="center" />
        <el-table-column prop="billTime" label="业务日期" width="170" align="center" />
        <el-table-column prop="goodsName" label="商品名称" min-width="160" show-overflow-tooltip />
        <el-table-column prop="partyName" label="往来方" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.partyName || '—' }}</span>
            <el-tag v-if="row.type === '入库'" size="small" type="info" effect="plain" style="margin-left: 6px;">供应商</el-tag>
            <el-tag v-else size="small" type="info" effect="plain" style="margin-left: 6px;">部门</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="number" label="数量" width="110" align="right">
          <template #default="{ row }">{{ Number(row.number || 0).toFixed(4) }}</template>
        </el-table-column>
        <el-table-column prop="amount" label="金额" width="140" align="right">
          <template #default="{ row }">¥ {{ Number(row.amount || 0).toFixed(3) }}</template>
        </el-table-column>
        <el-table-column prop="operatePerson" label="操作人" width="120" align="center" />
      </el-table>

      <!-- 分页 -->
      <div class="pagination">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          @current-change="handleQuery"
          @size-change="handleQuery"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { Search, RefreshLeft } from '@element-plus/icons-vue'
import { unifiedQuery } from '@/api/report'
import { loadAllGoodsForSelect } from '@/api/goods'
import { loadAllProviderForSelect } from '@/api/provider'
import { loadAllCustomerForSelect } from '@/api/customer'
import type { UnifiedQueryParams, UnifiedFlowRow, UnifiedFlowResponse, UnifiedFlowSummaryParam } from '@/types/report'
import { useECharts, CHART_COLORS } from '@/composables/useECharts'

// B2：三个下拉选项仅用 id + 名称，局部接口即可完整描述（无 any）
interface GoodsOption { id: number; goodsname: string }
interface ProviderOption { id: number; providername: string }
interface CustomerOption { id: number; customername: string }
interface OptionResponse<T> { data?: T[] }

const { chartRef, setOption, showLoading, hideLoading } = useECharts()

const loading = ref(false)
const tableData = ref<UnifiedFlowRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)

const searchForm = reactive({
  goodsid: null as number | null,
  providerid: null as number | null,
  customerid: null as number | null,
  type: '' as string,
  dateRange: null as string[] | null
})

const goodsOptions = ref<GoodsOption[]>([])
const providerOptions = ref<ProviderOption[]>([])
const customerOptions = ref<CustomerOption[]>([])

// 本页统计
const inCount = computed(() => tableData.value.filter((r) => r.type === '入库').length)
const outCount = computed(() => tableData.value.filter((r) => r.type === '出库').length)
const pageAmount = computed(() =>
  tableData.value.reduce((sum: number, r) => sum + Number(r.amount || 0), 0)
)

const renderChart = (rows: UnifiedFlowRow[]) => {
  const inAmount = rows
    .filter((r) => r.type === '入库')
    .reduce((s: number, r) => s + Number(r.amount || 0), 0)
  const outAmount = rows
    .filter((r) => r.type === '出库')
    .reduce((s: number, r) => s + Number(r.amount || 0), 0)
  setOption({
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      // ECharts 的 formatter 入参可能是对象或数组，此处按已知的数组形态窄化（无 any）
      formatter: (params: unknown) => {
        const p = (params as Array<{ name: string; value: number | string }>)[0]
        return `${p.name}<br/>金额：<b>¥${Number(p.value).toLocaleString()}</b>`
      }
    },
    grid: { left: '3%', right: '4%', bottom: '3%', containLabel: true },
    xAxis: { type: 'category', data: ['入库', '出库'] },
    yAxis: {
      type: 'value',
      axisLabel: { formatter: (v: number) => (v >= 10000 ? v / 10000 + '万' : v + '') }
    },
    series: [
      {
        type: 'bar',
        barMaxWidth: 80,
        data: [
          { value: Number(inAmount.toFixed(3)), itemStyle: { color: CHART_COLORS.in } },
          { value: Number(outAmount.toFixed(3)), itemStyle: { color: CHART_COLORS.out } }
        ]
      }
    ]
  })
}

const handleQuery = async () => {
  loading.value = true
  const params: UnifiedQueryParams = { page: page.value, limit: pageSize.value }
  if (searchForm.goodsid) params.goodsid = searchForm.goodsid
  if (searchForm.providerid) params.providerid = searchForm.providerid
  if (searchForm.customerid) params.customerid = searchForm.customerid
  // 全部时不传 type（后端 null/'all' 才会同时包含入库与出库）
  if (searchForm.type) params.type = searchForm.type
  if (searchForm.dateRange && searchForm.dateRange.length === 2) {
    params.startTime = searchForm.dateRange[0]
    params.endTime = searchForm.dateRange[1]
  }
  showLoading()
  try {
    const [res, allRes] = (await Promise.all([
      unifiedQuery(params),
      unifiedQuery({ ...params, page: 1, limit: 100000 })
    ])) as unknown as [UnifiedFlowResponse, UnifiedFlowResponse]
    tableData.value = res.data || []
    total.value = res.count || 0
    renderChart(allRes.data || [])
  } catch {
    tableData.value = []
    total.value = 0
    setOption({ xAxis: { type: 'category', data: [] }, series: [{ type: 'bar', data: [] }] })
  } finally {
    loading.value = false
    hideLoading()
  }
}

const handleReset = () => {
  searchForm.goodsid = null
  searchForm.providerid = null
  searchForm.customerid = null
  searchForm.type = ''
  searchForm.dateRange = null
  page.value = 1
  handleQuery()
}

const getSummary = (param: UnifiedFlowSummaryParam) => {
  const { columns, data } = param
  const sums: string[] = []
  columns.forEach((col, index: number) => {
    if (index === 0) {
      sums[index] = '本页合计'
      return
    }
    const prop = col.property
    if (prop === 'number' || prop === 'amount') {
      const total = data.reduce((s: number, row) => s + Number(row[prop] || 0), 0)
      sums[index] = col.property === 'amount' ? '¥ ' + total.toFixed(3) : total.toFixed(4)
    } else {
      sums[index] = ''
    }
  })
  return sums
}

const loadOptions = async () => {
  try {
    const [gRes, pRes, cRes] = await Promise.all([
      loadAllGoodsForSelect(),
      loadAllProviderForSelect(),
      loadAllCustomerForSelect()
    ])
    goodsOptions.value = (gRes as unknown as OptionResponse<GoodsOption>).data || []
    providerOptions.value = (pRes as unknown as OptionResponse<ProviderOption>).data || []
    customerOptions.value = (cRes as unknown as OptionResponse<CustomerOption>).data || []
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。三个下拉任一失败都会让整个 Promise.all 拒绝，
    // 过滤条件静默为空 —— 排查时无从判断是哪个接口挂了，故补诊断日志。
    console.warn('综合查询页加载下拉选项失败:', e)
  }
}

onMounted(() => {
  loadOptions()
  handleQuery()
})
</script>

<style scoped>
.chart-container {
  width: 100%;
  height: 320px;
}
.query-form {
  margin-bottom: 8px;
}
.stat-row {
  margin-bottom: 8px;
  padding: 12px 0;
  background: var(--bg-subtle, #fafafa);
  border-radius: 8px;
}
.pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
