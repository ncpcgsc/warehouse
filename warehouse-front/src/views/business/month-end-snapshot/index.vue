<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">月末库存快照</h1>
      <p class="page-header-desc">各月份月底自动生成的库存快照留档（每月末 23:55 自动生成，次日与启动时自动补检），支持按月份筛选、查看明细与删除</p>
    </div>
    <el-card>
      <!-- 工具栏：月份筛选 + 生成 + 导出 -->
      <div style="display:flex;gap:12px;margin-bottom:16px;flex-wrap:wrap;align-items:center;">
        <el-date-picker
          v-model="monthFilter"
          type="month"
          placeholder="按月份筛选（全部）"
          value-format="YYYY-MM"
          :clearable="true"
          style="width:180px"
          @change="loadMonths"
        />
        <el-button @click="monthFilter = ''; loadMonths()">全部月份</el-button>
        <div style="flex:1" />
        <el-button v-if="canCreate" type="success" @click="generateDialogVisible = true">
          <el-icon><Plus /></el-icon> 生成月末快照
        </el-button>
      </div>

      <!-- 月度摘要表：每行 = 一期快照（一个快照日期） -->
      <el-table :data="monthRows" border stripe v-loading="loading" style="width:100%">
        <el-table-column type="index" label="序号" width="60" />
        <el-table-column prop="month" label="快照月份" width="110" />
        <el-table-column prop="snapshotDate" label="快照日期" width="120" />
        <el-table-column prop="lastCreateTime" label="生成时间" width="180">
          <template #default="{ row }">{{ row.lastCreateTime || '-' }}</template>
        </el-table-column>
        <el-table-column prop="skuCount" label="商品 SKU 数" width="120" align="right" />
        <el-table-column prop="totalAmount" label="库存总金额" min-width="140" align="right">
          <template #default="{ row }">¥{{ Number(row.totalAmount || 0).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openDetail(row)">查看明细</el-button>
            <el-button v-if="canExport" type="success" link @click="handleExport(row)">导出</el-button>
            <el-button v-if="canDelete" type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="!loading && monthRows.length === 0" style="padding:24px 0;text-align:center;color:#94a3b8;">
        暂无快照记录。快照会在每月末 23:55 自动生成，也可点击右上角「生成月末快照」手动补生成。
      </div>
    </el-card>

    <!-- 明细抽屉：SKU 维度分页列表 -->
    <el-drawer v-model="detailVisible" :title="'快照明细 · ' + detailDate" size="72%" destroy-on-close>
      <div style="display:flex;gap:12px;margin-bottom:12px;align-items:center;flex-wrap:wrap;">
        <el-input
          v-model="detailKeyword"
          placeholder="搜索产品编码 / 名称 / 供应商"
          clearable
          style="width:260px"
          @keyup.enter="loadDetail"
          @clear="loadDetail"
        >
          <template #append>
            <el-button @click="loadDetail"><el-icon><Search /></el-icon></el-button>
          </template>
        </el-input>
        <div style="flex:1" />
        <span style="color:var(--el-color-primary);font-weight:bold;">
          本期库存总金额：¥{{ Number(detailTotalAmount || 0).toFixed(2) }}
        </span>
      </div>
      <el-table :data="detailRows" border stripe v-loading="detailLoading" style="width:100%">
        <el-table-column type="index" label="序号" width="60"
          :index="(i: number) => (detailPage - 1) * detailLimit + i + 1" />
        <el-table-column prop="productcode" label="产品编码" width="180" />
        <el-table-column prop="goodsname" label="备品备件名称" min-width="150" />
        <el-table-column prop="size" label="规格型号" width="120" />
        <el-table-column prop="goodspackage" label="单位" width="80" />
        <el-table-column prop="stockQuantity" label="库存数量" width="110" align="right" />
        <el-table-column prop="price" label="单价" width="100" align="right">
          <template #default="{ row }">{{ row.price != null ? '¥' + Number(row.price).toFixed(4) : '-' }}</template>
        </el-table-column>
        <el-table-column prop="stockAmount" label="库存金额" width="120" align="right">
          <template #default="{ row }">{{ row.stockAmount != null ? '¥' + Number(row.stockAmount).toFixed(2) : '-' }}</template>
        </el-table-column>
        <el-table-column prop="providername" label="供应商" width="150" />
      </el-table>
      <div style="display:flex;justify-content:flex-end;margin-top:12px;">
        <el-pagination
          v-model:current-page="detailPage"
          :page-size="detailLimit"
          :total="detailTotal"
          layout="total, prev, pager, next, jumper"
          @current-change="loadDetail"
        />
      </div>
    </el-drawer>

    <!-- 手动生成对话框 -->
    <el-dialog v-model="generateDialogVisible" title="生成月末快照" width="420px">
      <el-form label-width="90px">
        <el-form-item label="快照日期">
          <el-date-picker
            v-model="generateDate"
            type="date"
            value-format="YYYY-MM-DD"
            :clearable="false"
            style="width:100%"
          />
        </el-form-item>
      </el-form>
      <div style="color:var(--warning-color);font-size:13px;line-height:1.6;">
        将按<b>当前库存</b>生成该日期的快照；若该日期已有快照会被覆盖重建。日常月末快照由系统自动生成，此处仅用于补生成。
      </div>
      <template #footer>
        <el-button @click="generateDialogVisible = false">取消</el-button>
        <el-button type="success" :loading="generating" @click="handleGenerate">生成</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import {
  loadMonthSummaries, loadAllInventorySnapshot, deleteSnapshot,
  generateSnapshot, exportSnapshot
} from '@/api/inventorySnapshot'
import { downloadBlob } from '@/utils/download'
import { usePermission } from '@/composables/usePermission'

// 按钮可见性与后端 RBAC 一一对应（SaTokenConfigure 推导的 percode）：
//   /inventorySnapshot/generateSnapshot → inventorySnapshot:create（写库）
//   /inventorySnapshot/exportSnapshot   → inventorySnapshot:export
//   /inventorySnapshot/deleteSnapshot   → inventorySnapshot:delete（v1.8.21 新增，高危）
// ⚠ 这只是体验层，绝不可当成权限边界：真正的拦截在后端拦截器里。
const { hasPermission } = usePermission()
const canCreate = computed(() => hasPermission('inventorySnapshot:create'))
const canExport = computed(() => hasPermission('inventorySnapshot:export'))
const canDelete = computed(() => hasPermission('inventorySnapshot:delete'))

const loading = ref(false)
const monthFilter = ref('')
const monthRows = ref<any[]>([])

const loadMonths = async () => {
  loading.value = true
  try {
    const res: any = await loadMonthSummaries(monthFilter.value || '')
    monthRows.value = res.data || []
  } catch { monthRows.value = [] }
  loading.value = false
}

/* ---------- 明细抽屉 ---------- */
const detailVisible = ref(false)
const detailDate = ref('')
const detailTotalAmount = ref(0)
const detailKeyword = ref('')
const detailRows = ref<any[]>([])
const detailLoading = ref(false)
const detailPage = ref(1)
const detailLimit = 20
const detailTotal = ref(0)

const openDetail = (row: any) => {
  detailDate.value = row.snapshotDate
  detailTotalAmount.value = row.totalAmount || 0
  detailKeyword.value = ''
  detailPage.value = 1
  detailVisible.value = true
  loadDetail()
}

const loadDetail = async () => {
  detailLoading.value = true
  try {
    const res: any = await loadAllInventorySnapshot({
      snapshotDate: detailDate.value,
      keyword: detailKeyword.value || undefined,
      page: detailPage.value,
      limit: detailLimit
    })
    detailRows.value = res.data || []
    detailTotal.value = res.count || 0
  } catch { detailRows.value = [] }
  detailLoading.value = false
}

/* ---------- 导出 ---------- */
const handleExport = async (row: any) => {
  try {
    const blob: any = await exportSnapshot(row.snapshotDate)
    downloadBlob(blob, '库存快照_' + row.snapshotDate + '.xlsx')
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。全局拦截器已弹提示，此处只补诊断日志。
    console.warn('导出库存快照失败:', e)
  }
}

/* ---------- 删除（高危：历史留档不可重算） ---------- */
const handleDelete = async (row: any) => {
  try {
    await ElMessageBox.confirm(
      `将删除 ${row.snapshotDate} 的整期库存快照：共 ${row.skuCount} 个 SKU，`
      + `库存总金额 ¥${Number(row.totalAmount || 0).toFixed(2)}。`
      + `快照是历史月末留档，删除后无法由当前库存重算。是否继续？`,
      '删除库存快照',
      { type: 'error', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    )
  } catch { return }
  try {
    const res: any = await deleteSnapshot(row.snapshotDate)
    if (res.code === 200) {
      ElMessage.success(res.msg || '删除成功')
      loadMonths()
    } else {
      ElMessage.error(res.msg || '删除失败')
    }
  } catch { ElMessage.error('删除失败') }
}

/* ---------- 手动生成 ---------- */
const generateDialogVisible = ref(false)
const generateDate = ref('')
const generating = ref(false)

const handleGenerate = async () => {
  generating.value = true
  try {
    const res: any = await generateSnapshot(generateDate.value)
    if (res.code === 200) {
      ElMessage.success(res.msg || '库存快照生成成功')
      generateDialogVisible.value = false
      loadMonths()
    } else {
      ElMessage.error(res.msg || '生成失败')
    }
  } catch { ElMessage.error('生成失败') }
  generating.value = false
}

onMounted(async () => {
  generateDate.value = new Date().toISOString().slice(0, 10)
  await loadMonths()
})
</script>

