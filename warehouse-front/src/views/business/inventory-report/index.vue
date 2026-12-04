<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">现有库存报表</h1>
      <p class="page-header-desc">按仓库与分类查询当前在库数量与金额，支持导出 Excel</p>
    </div>
    <el-card>
      <!-- v1.8.61：页头标题已上移至 .page-header，此处仅保留动态汇总行，避免同屏重复标题 -->
      <div class="report-toolbar">
        <div class="report-summary">
          共 <b>{{ tableData.length }}</b> 种备品备件，库存总金额
          <b class="summary-amount">¥{{ totalStockValue.toFixed(2) }}</b>
        </div>
        <div style="display:flex;gap:8px">
          <el-input v-model="searchKey" placeholder="搜索产品编码/名称/供应商" clearable style="width:280px" @input="handleSearch" />
          <el-button @click="handleRefresh">
            <el-icon><Refresh /></el-icon> 刷新
          </el-button>
          <el-button type="success" plain :loading="exporting" @click="handleExport">
            <el-icon><Download /></el-icon> 导出 Excel
          </el-button>
        </div>
      </div>

      <el-table :data="filteredData" border stripe max-height="calc(100vh - 280px)" v-loading="loading">
        <el-table-column type="index" label="序号" width="55" align="center" />
        <el-table-column prop="productcode" label="产品编码" width="190" sortable />
        <el-table-column prop="goodsname" label="备品备件名称" min-width="140" sortable />
        <el-table-column prop="size" label="规格型号" width="120" />
        <el-table-column prop="goodspackage" label="单位" width="70" align="center" />
        <el-table-column prop="number" label="库存数量" width="100" align="right" sortable>
          <template #default="{ row }">
            <el-tag :type="row.number === 0 ? 'danger' : row.number <= (row.dangerNum || 0) ? 'warning' : 'success'" size="small" effect="dark">
              {{ row.number }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="price" label="单价(¥)" width="110" align="right" sortable>
          <template #default="{ row }">{{ row.price != null ? row.price.toFixed(4) : '-' }}</template>
        </el-table-column>
        <el-table-column prop="stockValue" label="库存金额(¥)" width="130" align="right" sortable>
          <template #default="{ row }">
            <span :style="{ fontWeight: 600, color: row.stockValue > 10000 ? 'var(--danger-color)' : 'var(--text-primary)' }">
              {{ row.stockValue.toFixed(2) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="providername" label="供应商" min-width="120" />
        <el-table-column prop="dangernum" label="安全库存" width="90" align="right" />
        <el-table-column label="库存状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.number === 0" type="danger" size="small">缺货</el-tag>
            <el-tag v-else-if="row.number <= (row.dangerNum || 0)" type="warning" size="small">低库存</el-tag>
            <el-tag v-else type="success" size="small">正常</el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Download } from '@element-plus/icons-vue'
import { loadInventoryReport } from '@/api/inventoryReport'
import { exportInventoryReport } from '@/api/report'
import { downloadExcelBlob, excelDateTag } from '@/utils/download'

const loading = ref(false)
const searchKey = ref('')
const tableData = ref<any[]>([])
const totalStockValue = ref(0)

const filteredData = computed(() => {
  const key = searchKey.value.toLowerCase()
  if (!key) return tableData.value
  return tableData.value.filter((row: any) =>
    (row.productcode && row.productcode.toLowerCase().includes(key)) ||
    (row.goodsname && row.goodsname.toLowerCase().includes(key)) ||
    (row.providername && row.providername.toLowerCase().includes(key))
  )
})

const handleSearch = () => { /* computed 自动响应 */ }
const handleRefresh = async () => {
  await fetchData()
  ElMessage.success('数据已刷新')
}

const fetchData = async () => {
  loading.value = true
  try {
    const res: any = await loadInventoryReport()
    if (res && res.data) {
      tableData.value = res.data || []
      totalStockValue.value = res.totalStockValue || 0
    } else if (res && res.code === 0) {
      tableData.value = res.data || []
      totalStockValue.value = res.totalStockValue || 0
    } else if (Array.isArray(res)) {
      tableData.value = res
      totalStockValue.value = res.reduce((sum: number, r: any) => sum + (r.stockValue || 0), 0)
    }
  } catch {
    ElMessage.error('获取库存数据失败')
  } finally {
    loading.value = false
  }
}

// v1.8.57：keyword 与页面搜索框同值，后端按同一口径过滤，所见即所导出
const exporting = ref(false)
const handleExport = async () => {
  if (exporting.value) return
  exporting.value = true
  try {
    const params: any = {}
    if (searchKey.value.trim()) params.keyword = searchKey.value.trim()
    const blob: any = await exportInventoryReport(params)
    downloadExcelBlob(blob, `现有库存报表_${excelDateTag()}.xlsx`)
    ElMessage.success('已导出现有库存报表')
  } catch (e: any) {
    ElMessage.error(e?.message || '导出失败，请重试')
  } finally {
    exporting.value = false
  }
}

onMounted(fetchData)
</script>

<style scoped>
/* v1.8.61：工具栏原先用内联 style 拼装，改为类 + 变量，颜色与全站统一 */
.report-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.report-summary {
  font-size: 13px;
  color: var(--text-secondary);
}
.report-summary b {
  color: var(--text-primary);
}
.report-summary .summary-amount {
  color: var(--chart-stock);
  font-size: 15px;
}
</style>
