<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">调拨管理</h1>
      <p class="page-header-desc">部门间备件转移台账：出库时已扣减全局库存，此处登记「谁调给谁、调了什么」用于追溯备件去向</p>
    </div>
    <el-card>
      <div class="toolbar">
        <el-form :inline="true" @submit.prevent>
          <el-form-item label="状态">
            <el-select v-model="filters.status" placeholder="全部" clearable style="width:140px" @change="reload">
              <el-option label="待审核" :value="0" />
              <el-option label="已执行" :value="1" />
              <el-option label="已驳回" :value="2" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button v-if="canCreate" type="primary" @click="handleAdd">
              <el-icon><Plus /></el-icon> 发起调拨
            </el-button>
          </el-form-item>
        </el-form>
      </div>

      <el-table :data="rows" border stripe v-loading="loading">
        <el-table-column prop="id" label="单号" width="80" />
        <el-table-column prop="fromcustomername" label="调出部门" min-width="120" />
        <el-table-column prop="tocustomername" label="调入部门" min-width="120" />
        <el-table-column prop="applyuser" label="申请人" width="100" />
        <el-table-column prop="applytime" label="申请时间" width="160" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="operateperson" label="处理人" width="100" />
        <el-table-column prop="remark" label="备注" show-overflow-tooltip />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openItems(row)">查看明细</el-button>
            <template v-if="row.status === 0">
              <el-button v-if="canExecute" type="success" link @click="handleExecute(row)">执行</el-button>
              <el-button v-if="canReject" type="danger" link @click="handleReject(row)">驳回</el-button>
            </template>
            <el-button v-if="row.status !== 1 && canDelete" type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:page="page" v-model:limit="limit" :total="total" @change="reload" />
    </el-card>

    <!-- 发起调拨弹窗 -->
    <el-dialog v-model="addVisible" title="发起调拨" width="820px" @closed="resetForm">
      <el-form :model="form" :rules="formRules" ref="formRef" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="调出部门" prop="fromcustomerid">
              <el-select v-model="form.fromcustomerid" placeholder="选择调出部门" filterable style="width:100%">
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="调入部门" prop="tocustomerid">
              <el-select v-model="form.tocustomerid" placeholder="选择调入部门" filterable style="width:100%">
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注">
          <el-input v-model="form.remark" placeholder="可选" />
        </el-form-item>

        <el-divider content-position="left">调拨备件明细</el-divider>
        <div class="items-toolbar">
          <el-button type="primary" @click="openGoodsDialog" :disabled="!form.fromcustomerid || !form.tocustomerid">
            <el-icon><Plus /></el-icon> 添加备件
          </el-button>
          <span v-if="!form.fromcustomerid || !form.tocustomerid" class="tip">请先选择调出与调入部门</span>
        </div>
        <el-table :data="form.items" border stripe max-height="300">
          <el-table-column type="index" label="#" width="50" />
          <el-table-column label="产品编码" prop="productcode" width="150" />
          <el-table-column label="备品备件" prop="goodsname" min-width="120" />
          <el-table-column label="规格" prop="size" width="90" />
          <el-table-column label="数量" width="130">
            <template #default="{ row }">
              <el-input-number v-model="row.number" :min="0.0001" :max="999999999" :precision="4" size="small" controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="80" fixed="right">
            <template #default="{ row }">
              <el-button type="danger" link @click="removeItem(row)">移除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-form>
      <template #footer>
        <el-button @click="addVisible = false">取消</el-button>
        <el-button type="primary" :disabled="form.items.length === 0" :loading="submitting" @click="submit">提交调拨</el-button>
      </template>
    </el-dialog>

    <!-- 备件选择弹窗 -->
    <el-dialog v-model="goodsVisible" title="选择备品备件（现有库存合计）" width="860px" append-to-body>
      <el-alert type="info" :closable="false" class="goods-tip">
        <template #title>共 {{ filteredGoods.length }} 种物料 · 现有库存合计 {{ totalStockSum }} 件</template>
        <div class="tip-text">按物料聚合展示库存合计（仅统计库存 &gt; 0 的物料）。</div>
      </el-alert>
      <el-input v-model="goodsKey" placeholder="搜索名称或产品编码" clearable style="margin-bottom:12px" />
      <el-table :data="filteredGoods" border stripe max-height="380" @row-click="pickGoods" style="cursor:pointer">
        <el-table-column prop="productcode" label="产品编码" width="170" />
        <el-table-column prop="goodsname" label="名称" min-width="120" />
        <el-table-column prop="size" label="规格" width="100" />
        <el-table-column prop="number" label="现有库存合计" width="120" align="right">
          <template #default="{ row }"><el-tag :type="row.number > 0 ? 'success' : 'danger'" size="small">{{ row.number }}</el-tag></template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 明细查看弹窗 -->
    <el-dialog v-model="itemsVisible" :title="'调拨单明细 #' + currentId" width="720px">
      <el-descriptions :column="2" border size="small" v-if="currentHead">
        <el-descriptions-item label="调出部门">{{ currentHead.fromcustomername }}</el-descriptions-item>
        <el-descriptions-item label="调入部门">{{ currentHead.tocustomername }}</el-descriptions-item>
        <el-descriptions-item label="申请人">{{ currentHead.applyuser }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusType(currentHead.status)" size="small">{{ statusText(currentHead.status) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="处理人">{{ currentHead.operateperson || '-' }}</el-descriptions-item>
        <el-descriptions-item label="驳回原因" v-if="currentHead.rejectreason">{{ currentHead.rejectreason }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="itemRows" border stripe style="margin-top:12px">
        <el-table-column type="index" label="#" width="50" />
        <el-table-column prop="productcode" label="产品编码" width="150" />
        <el-table-column prop="goodsname" label="备品备件" />
        <el-table-column prop="size" label="规格" width="90" />
        <el-table-column prop="number" label="数量" width="70" align="right" />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { loadAllTransfer, loadTransferItems, addTransfer, executeTransfer, rejectTransfer, deleteTransfer } from '@/api/transfer'
import { loadAllCustomerForSelect } from '@/api/customer'
import { loadAllGoodsForSelect } from '@/api/goods'
import { usePermission } from '@/composables/usePermission'
import AppPagination from '@/components/AppPagination.vue'
// v1.8.84 / P2-5：页面内宽松类型收敛为具名类型（契约类型已由 api/transfer.ts 导出）
import type { TransferItemRecord, TransferPayload, TransferQuery, TransferRecord } from '@/api/transfer'
import type { Customer } from '@/types/customer'
import type { Goods as GoodsEntity } from '@/types/goods'

const { hasPermission } = usePermission()
const canCreate = computed(() => hasPermission('transfer:create'))
const canExecute = computed(() => hasPermission('transfer:execute'))
const canReject = computed(() => hasPermission('transfer:reject'))
const canDelete = computed(() => hasPermission('transfer:delete'))

const rows = ref<TransferRecord[]>([])
const total = ref(0)
const page = ref(1)
const limit = ref(10)
const loading = ref(false)

const filters = reactive({ status: null as number | null })

const customers = ref<Customer[]>([])
const goodsList = ref<GoodsEntity[]>([])

const addVisible = ref(false)
const submitting = ref(false)
const form = reactive({ fromcustomerid: null as number | null, tocustomerid: null as number | null, remark: '', items: [] as TransferItemRecord[] })
const formRef = ref<FormInstance>()
const formRules = {
  fromcustomerid: [{ required: true, message: '请选择调出部门', trigger: 'change' }],
  tocustomerid: [{ required: true, message: '请选择调入部门', trigger: 'change' }]
}

const goodsVisible = ref(false)
const goodsKey = ref('')
const itemsVisible = ref(false)
const currentId = ref(0)
const currentHead = ref<TransferRecord | null>(null)
const itemRows = ref<TransferItemRecord[]>([])

const filteredGoods = computed(() => {
  const key = goodsKey.value.toLowerCase()
  // 现有库存合计：按物料聚合后的总数量，仅统计库存 > 0 的物料
  const map = new Map<number, GoodsEntity>()
  for (const g of goodsList.value) {
    const qty = Number(g.number || 0)
    if (!(qty > 0)) continue
    const exist = map.get(g.id)
    if (exist) exist.number = Number(exist.number) + qty
    else map.set(g.id, { ...g, number: qty })
  }
  let list = Array.from(map.values())
  if (key) {
    list = list.filter((g: GoodsEntity) => (g.goodsname && g.goodsname.toLowerCase().includes(key)) || (g.productcode && g.productcode.toLowerCase().includes(key)))
  }
  return list.sort((a: GoodsEntity, b: GoodsEntity) => Number(b.number) - Number(a.number))
})

/** 现有库存合计（统计字段用） */
const totalStockSum = computed(() =>
  filteredGoods.value.reduce((s: number, g: GoodsEntity) => s + Number(g.number || 0), 0))

function statusText(s: number) {
  return s === 0 ? '待审核' : s === 1 ? '已执行' : '已驳回'
}
function statusType(s: number): 'warning' | 'success' | 'danger' {
  return s === 0 ? 'warning' : s === 1 ? 'success' : 'danger'
}

async function reload() {
  loading.value = true
  try {
    const params: TransferQuery = { page: page.value, limit: limit.value }
    if (filters.status !== null) params.status = filters.status
    const res = (await loadAllTransfer(params)) as unknown as { data?: TransferRecord[]; count?: number; total?: number }
    rows.value = res.data || []
    total.value = res.count || res.total || 0
  } catch {
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
  }
}

function handleAdd() {
  form.fromcustomerid = null
  form.tocustomerid = null
  form.remark = ''
  form.items = []
  addVisible.value = true
}

function openGoodsDialog() {
  goodsKey.value = ''
  goodsVisible.value = true
}

function pickGoods(row: GoodsEntity) {
  if (form.items.some((i: TransferItemRecord) => i.goodsid === row.id)) {
    ElMessage.warning('该备件已在明细中')
    return
  }
  form.items.push({
    goodsid: row.id,
    productcode: row.productcode,
    goodsname: row.goodsname,
    size: row.size,
    number: 1,
    remark: ''
  })
  goodsVisible.value = false
}

function removeItem(row: TransferItemRecord) {
  form.items = form.items.filter((i: TransferItemRecord) => i.goodsid !== row.goodsid)
}

function resetForm() {
  form.fromcustomerid = null
  form.tocustomerid = null
  form.remark = ''
  form.items = []
}

async function submit() {
  try {
    await formRef.value?.validate()
  } catch { return }

  if (form.fromcustomerid === form.tocustomerid) {
    ElMessage.warning('调出与调入部门不能相同')
    return
  }
  if (form.items.length === 0) {
    ElMessage.warning('请至少添加一项备件')
    return
  }
  if (form.items.some((i: TransferItemRecord) => !i.number || i.number <= 0)) {
    ElMessage.warning('数量必须大于0')
    return
  }
  submitting.value = true
  try {
    const payload: TransferPayload = {
      fromcustomerid: form.fromcustomerid,
      tocustomerid: form.tocustomerid,
      remark: form.remark,
      items: form.items.map((i: TransferItemRecord) => ({ goodsid: i.goodsid, number: i.number, remark: i.remark }))
    }
    const res = (await addTransfer(payload)) as unknown as { code?: number; msg?: string }
    if (res.code === 200) {
      ElMessage.success('调拨单已提交，等待库管员审核')
      addVisible.value = false
      reload()
    } else {
      ElMessage.error(res.msg || '提交失败')
    }
  } catch {
    ElMessage.error('提交失败')
  } finally {
    submitting.value = false
  }
}

async function openItems(row: TransferRecord) {
  currentId.value = row.id
  currentHead.value = row
  try {
    const res = (await loadTransferItems(row.id)) as unknown as { data?: TransferItemRecord[] }
    itemRows.value = res.data || []
    itemsVisible.value = true
  } catch {
    ElMessage.error('加载明细失败')
  }
}

async function handleExecute(row: TransferRecord) {
  await ElMessageBox.confirm(`确认执行调拨单 #${row.id}（${row.fromcustomername} → ${row.tocustomerid}）？`, '执行调拨', { type: 'warning' })
  const res = (await executeTransfer(row.id)) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已执行')
    itemsVisible.value = false
    reload()
  } else {
    ElMessage.error(res.msg || '执行失败')
  }
}

async function handleReject(row: TransferRecord) {
  const { value } = await ElMessageBox.prompt('请输入驳回原因', '驳回调拨', {
    inputType: 'textarea',
    inputValidator: (v: string) => (v && v.trim().length > 0) || '驳回原因不能为空'
  }).catch(() => ({ value: '' }))
  if (!value) return
  const res = (await rejectTransfer(row.id, value)) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已驳回')
    itemsVisible.value = false
    reload()
  } else {
    ElMessage.error(res.msg || '驳回失败')
  }
}

async function handleDelete(row: TransferRecord) {
  await ElMessageBox.confirm('确认删除该调拨单？', '提示', { type: 'warning' })
  const res = (await deleteTransfer(row.id)) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已删除')
    reload()
  } else {
    ElMessage.error(res.msg || '删除失败')
  }
}

onMounted(async () => {
  try {
    const [cRes, gRes] = await Promise.all([loadAllCustomerForSelect(), loadAllGoodsForSelect()])
    customers.value = (cRes as unknown as { data?: Customer[] }).data || []
    goodsList.value = (gRes as unknown as { data?: GoodsEntity[] }).data || []
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。仅补诊断日志，不改变 UI 行为（reload 仍照常执行）。
    console.warn('调拨页加载部门/商品下拉失败:', e)
  }
  reload()
})
</script>

<style scoped>
.toolbar { margin-bottom: 12px; }
.items-toolbar { margin-bottom: 10px; display: flex; align-items: center; gap: 12px; }
.tip { color: var(--warning-color); font-size: 12px; }

/* v1.7.0 选货弹窗：物料聚合展示 */
.goods-tip { margin-bottom: 12px; }
.tip-text { font-size: 12px; color: var(--el-text-color-secondary, #909399); margin-top: 2px; }
</style>
