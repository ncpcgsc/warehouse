<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">盘点管理</h1>
      <p class="page-header-desc">账实核对：新建盘点快照账面数量 → 录入实盘 → 提交 → 库管员审核按盈亏差额自动调账</p>
    </div>
    <el-card>
      <div class="toolbar">
        <el-form :inline="true" @submit.prevent>
          <el-form-item label="状态">
            <el-select v-model="filters.status" placeholder="全部" clearable style="width:140px" @change="reload">
              <el-option label="草稿" :value="0" />
              <el-option label="待审核" :value="1" />
              <el-option label="已审核" :value="2" />
              <el-option label="已作废" :value="3" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button v-if="canCreate" type="primary" @click="handleAdd">
              <el-icon><Plus /></el-icon> 发起盘点
            </el-button>
          </el-form-item>
        </el-form>
      </div>

      <!-- v1.8.19：自定义空态文案（el-table 默认「暂无数据」易被误判为卡死） -->
      <el-table :data="rows" border stripe v-loading="loading" empty-text="暂无盘点单，点击左上角「发起盘点」创建">
        <el-table-column prop="id" label="单号" width="80" />
        <el-table-column prop="title" label="盘点名称" min-width="160" />
        <el-table-column prop="stockuser" label="盘点人" width="100" />
        <el-table-column prop="stocktime" label="盘点时间" width="160" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="operateperson" label="审核人" width="100" />
        <el-table-column prop="remark" label="备注" show-overflow-tooltip />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openItems(row)">盘点明细</el-button>
            <el-button v-if="row.status === 0 && canSubmit" type="warning" link @click="handleSubmit(row)">提交</el-button>
            <el-button v-if="row.status === 1 && canAdjust" type="success" link @click="handleAudit(row)">审核调账</el-button>
            <el-button v-if="(row.status === 0 || row.status === 1) && canVoid" type="info" link @click="handleVoid(row)">作废</el-button>
            <el-button v-if="row.status === 0 && canDelete" type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:page="page" v-model:limit="limit" :total="total" @change="reload" />
    </el-card>

    <!-- 发起盘点弹窗 -->
    <el-dialog v-model="addVisible" title="发起盘点" width="480px" @closed="resetForm">
      <el-form :model="form" :rules="formRules" ref="formRef" label-width="90px">
        <el-form-item label="盘点名称" prop="title">
          <el-input v-model="form.title" placeholder="如：2026年9月月度盘点" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="3" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">发起盘点</el-button>
      </template>
    </el-dialog>

    <!-- 盘点明细弹窗 -->
    <el-dialog v-model="itemsVisible" :title="'盘点明细 #' + currentId" width="880px">
      <el-descriptions :column="2" border size="small" v-if="currentHead">
        <el-descriptions-item label="盘点名称">{{ currentHead.title }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusType(currentHead.status)" size="small">{{ statusText(currentHead.status) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="盘点人">{{ currentHead.stockuser }}</el-descriptions-item>
        <el-descriptions-item label="盘点时间">{{ currentHead.stocktime }}</el-descriptions-item>
      </el-descriptions>
      <el-alert
        v-if="currentHead && currentHead.status === 0"
        title="实盘数量已默认为账面数量，只改有差异的行并点「保存」；或点「未盘明细按账面数量填充」一键落库后提交"
        type="info" :closable="false" show-icon style="margin:12px 0"
      />
      <div v-if="currentHead && currentHead.status === 0 && canUpdate" style="display:flex;justify-content:flex-end;margin-bottom:8px">
        <el-button type="warning" @click="fillByBook">未盘明细按账面数量填充</el-button>
      </div>
      <el-table :data="itemRows" border stripe max-height="420" style="margin-top:12px">
        <el-table-column type="index" label="#" width="50" />
        <el-table-column prop="productcode" label="产品编码" width="150" />
        <el-table-column prop="goodsname" label="备品备件" min-width="120" />
        <el-table-column prop="size" label="规格" width="90" />
        <el-table-column prop="booknumber" label="账面数量" width="90" align="right" />
        <el-table-column label="实盘数量" width="150">
          <template #default="{ row }">
            <el-input-number
              v-if="currentHead && currentHead.status === 0"
              v-model="row.realnumber" :min="0" :max="999999999" :precision="4" size="small" controls-position="right" style="width:120px"
            />
            <span v-else>{{ row.realnumber != null ? row.realnumber : '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="盈亏" width="90" align="right">
          <template #default="{ row }">
            <span v-if="row.diffnumber != null" :style="{ color: row.diffnumber > 0 ? 'var(--warning-color)' : row.diffnumber < 0 ? 'var(--danger-color)' : '' }">
              {{ row.diffnumber > 0 ? '+' : '' }}{{ row.diffnumber }}
            </span>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button v-if="currentHead && currentHead.status === 0 && canUpdate" type="primary" link @click="saveReal(row)">保存</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  loadAllStocktaking, loadStocktakingItems, addStocktaking, updateRealNumber,
  submitStocktaking, auditStocktaking, voidStocktaking, deleteStocktaking, fillRealNumberByBook
} from '@/api/stocktaking'
import { usePermission } from '@/composables/usePermission'
import AppPagination from '@/components/AppPagination.vue'
// v1.8.84 / P2-5：页面内 any 收敛为具名类型（契约类型已由 api/stocktaking.ts 导出）
import type { StocktakingItemRecord, StocktakingQuery, StocktakingRecord } from '@/api/stocktaking'

const { hasPermission } = usePermission()
const canCreate = computed(() => hasPermission('stocktaking:create'))
const canSubmit = computed(() => hasPermission('stocktaking:submit'))
const canUpdate = computed(() => hasPermission('stocktaking:update'))
const canAdjust = computed(() => hasPermission('stocktaking:adjust'))
const canVoid = computed(() => hasPermission('stocktaking:void'))
const canDelete = computed(() => hasPermission('stocktaking:delete'))

const rows = ref<StocktakingRecord[]>([])
const total = ref(0)
const page = ref(1)
const limit = ref(10)
const loading = ref(false)

const filters = reactive({ status: null as number | null })

const addVisible = ref(false)
const submitting = ref(false)
const form = reactive({ title: '', remark: '' })
const formRef = ref<FormInstance>()
const formRules = {
  title: [{ required: true, message: '请填写盘点名称', trigger: 'blur' }]
}

const itemsVisible = ref(false)
const currentId = ref(0)
const currentHead = ref<StocktakingRecord | null>(null)
const itemRows = ref<StocktakingItemRecord[]>([])

function statusText(s: number) {
  return s === 0 ? '草稿' : s === 1 ? '待审核' : s === 2 ? '已审核' : '已作废'
}
function statusType(s: number): 'info' | 'warning' | 'success' | 'danger' {
  return s === 0 ? 'info' : s === 1 ? 'warning' : s === 2 ? 'success' : 'danger'
}

async function reload() {
  loading.value = true
  try {
    const params: StocktakingQuery = { page: page.value, limit: limit.value }
    if (filters.status !== null) params.status = filters.status
    const res = await loadAllStocktaking(params) as unknown as {
      data?: StocktakingRecord[]; count?: number; total?: number
    }
    rows.value = res.data || []
    total.value = res.count || res.total || 0
  } catch {
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
  }
}

function handleAdd() {
  form.title = ''
  form.remark = ''
  addVisible.value = true
}

function resetForm() {
  form.title = ''
  form.remark = ''
}

async function submit() {
  try {
    await formRef.value?.validate()
  } catch { return }
  submitting.value = true
  try {
    const res = await addStocktaking({ title: form.title, remark: form.remark }) as unknown as { code?: number; msg?: string }
    if (res.code === 200) {
      ElMessage.success('盘点单已创建，请录入实盘数量')
      addVisible.value = false
      reload()
    } else {
      ElMessage.error(res.msg || '发起失败')
    }
  } catch {
    ElMessage.error('发起失败')
  } finally {
    submitting.value = false
  }
}

async function openItems(row: StocktakingRecord) {
  currentId.value = row.id
  currentHead.value = row
  try {
    const res = await loadStocktakingItems(row.id) as unknown as { data?: StocktakingItemRecord[] }
    const list = res.data || []
    // v1.7.1：实盘数量默认为账面数量 —— 草稿态未录入的行先在界面上预填（可改），
    // 持久化用「未盘明细按账面数量填充」按钮（后端只写 realnumber IS NULL 的行）
    if (row.status === 0) {
      for (const it of list) {
        if (it.realnumber == null && it.booknumber != null) it.realnumber = it.booknumber
      }
    }
    itemRows.value = list
    itemsVisible.value = true
  } catch {
    ElMessage.error('加载明细失败')
  }
}

/** 未盘明细按账面数量填充（后端持久化，仅 realnumber 为空的行） */
async function fillByBook() {
  await ElMessageBox.confirm('将所有未录入的明细实盘数量默认为账面数量？已手工录入的行保持不变。', '按账面数量填充', { type: 'warning' })
  const res = await fillRealNumberByBook(currentId.value) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success(res.msg || '已填充')
    // 重新加载明细并保持预填显示
    const r = await loadStocktakingItems(currentId.value) as unknown as { data?: StocktakingItemRecord[] }
    itemRows.value = r.data || []
  } else {
    ElMessage.error(res.msg || '填充失败')
  }
}

async function saveReal(row: StocktakingItemRecord) {
  if (row.realnumber == null || row.realnumber < 0) {
    ElMessage.warning('实盘数量不合法')
    return
  }
  const res = await updateRealNumber(currentId.value, row.id, row.realnumber) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已保存')
  } else {
    ElMessage.error(res.msg || '保存失败')
  }
}

async function handleSubmit(row: StocktakingRecord) {
  await ElMessageBox.confirm(`提交盘点单 #${row.id}「${row.title}」？提交后待库管员审核。`, '提交盘点', { type: 'warning' })
  const res = await submitStocktaking(row.id) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已提交')
    reload()
  } else {
    ElMessage.error(res.msg || '提交失败')
  }
}

async function handleAudit(row: StocktakingRecord) {
  await ElMessageBox.confirm(
    `审核盘点单 #${row.id}「${row.title}」？将按盈亏差额（实盘-账面）自动调整库存，不可撤销。`,
    '审核调账', { type: 'warning', confirmButtonText: '确认调账' }
  )
  const res = await auditStocktaking(row.id) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已审核并调账')
    itemsVisible.value = false
    reload()
  } else {
    ElMessage.error(res.msg || '审核失败')
  }
}

async function handleVoid(row: StocktakingRecord) {
  await ElMessageBox.confirm(`作废盘点单 #${row.id}「${row.title}」？（不调整库存）`, '作废', { type: 'warning' })
  const res = await voidStocktaking(row.id) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已作废')
    reload()
  } else {
    ElMessage.error(res.msg || '作废失败')
  }
}

async function handleDelete(row: StocktakingRecord) {
  await ElMessageBox.confirm('确认删除该盘点单？', '提示', { type: 'warning' })
  const res = await deleteStocktaking(row.id) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已删除')
    reload()
  } else {
    ElMessage.error(res.msg || '删除失败')
  }
}

onMounted(reload)
</script>

<style scoped>
.toolbar { margin-bottom: 12px; }
</style>
