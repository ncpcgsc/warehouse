<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">我的申请</h1>
      <p class="page-header-desc">各部门可在此提交出库申请单，由库管员确认后生成出库</p>
    </div>
    <el-card>
      <div class="toolbar">
        <el-form :inline="true" @submit.prevent>
          <el-form-item label="状态">
            <el-select v-model="filters.status" placeholder="全部" clearable style="width:140px" @change="reload">
              <el-option label="待确认" :value="0" />
              <el-option label="已出库" :value="1" />
              <el-option label="已驳回" :value="2" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" @click="handleAdd">
              <el-icon><Plus /></el-icon> 提交申请
            </el-button>
          </el-form-item>
        </el-form>
      </div>

      <el-table :data="rows" border stripe v-loading="loading" @sort-change="handleSort">
        <el-table-column prop="id" label="单号" width="80" />
        <el-table-column prop="customername" label="领用部门" />
        <el-table-column prop="applyuser" label="申请人" width="100" />
        <el-table-column prop="applytime" label="申请时间" width="160" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="operateperson" label="处理人" width="100" />
        <el-table-column prop="remark" label="备注" show-overflow-tooltip />
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openItems(row)">查看明细</el-button>
            <el-button v-if="row.status === 0 || row.status === 2" type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:page="page" v-model:limit="limit" :total="total" @change="reload" />
    </el-card>

    <!-- 提交申请弹窗 -->
    <el-dialog v-model="addVisible" title="提交出库申请" width="820px" @closed="resetForm">
      <el-form :model="form" :rules="formRules" ref="formRef" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="领用部门" prop="customerid">
              <el-select v-model="form.customerid" placeholder="选择领用部门" filterable :disabled="deptLocked" style="width:100%">
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="备注">
              <el-input v-model="form.remark" placeholder="可选" />
            </el-form-item>
          </el-col>
        </el-row>

        <el-divider content-position="left">申请备件明细</el-divider>
        <div class="items-toolbar">
          <el-button type="primary" @click="openGoodsDialog" :disabled="!form.customerid">
            <el-icon><Plus /></el-icon> 添加备件
          </el-button>
          <span v-if="!form.customerid" class="tip">请先选择领用部门</span>
        </div>
        <el-table :data="form.items" border stripe max-height="300">
          <el-table-column type="index" label="#" width="50" />
          <el-table-column label="产品编码" prop="productcode" width="150" />
          <el-table-column label="备品备件" prop="goodsname" min-width="120" />
          <el-table-column label="规格" prop="size" width="90" />
          <el-table-column label="库存" width="70" align="right">
            <template #default="{ row }"><el-tag :type="row.stock > 0 ? 'success' : 'danger'" size="small">{{ row.stock }}</el-tag></template>
          </el-table-column>
          <el-table-column label="数量" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.number" :min="0.0001" :max="Math.min(row.stock, 999999999)" :precision="4" size="small" controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="出库价" width="110" align="right">
            <template #default="{ row }">{{ row.saleprice != null ? '¥' + Number(row.saleprice).toFixed(4) : '-' }}</template>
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
        <el-button type="primary" :disabled="form.items.length === 0" :loading="submitting" @click="submit">提交申请</el-button>
      </template>
    </el-dialog>

    <!-- 备件选择弹窗：现有库存汇总（入库/出库流水汇总口径），点行选中带入明细 -->
    <el-dialog v-model="goodsVisible" title="选择备品备件（现有库存 · 库存大于 0）" width="1000px" append-to-body>
      <el-alert type="info" :closable="false" class="goods-tip">
        <template #title>
          现有库存 {{ stockTotal }} 种物料 · 本页库存合计 {{ stockPageSum }} 件
        </template>
        <div class="tip-text">
          每行是一种物料的库存合计（现有库存数量 = 入库合计 − 出库合计）。点击行选中物料带入领用明细。
        </div>
      </el-alert>
      <el-input
        v-model="goodsKey"
        placeholder="搜索名称 / 产品编码 / 规格"
        clearable
        style="margin-bottom:12px"
        @input="onGoodsSearchInput"
        @keyup.enter="onGoodsSearchInput"
        @clear="onGoodsSearchInput"
      />
      <el-table
        :data="stockRows"
        border
        stripe
        v-loading="stockLoading"
        max-height="420"
        style="cursor:pointer"
        @row-click="pickGoods"
      >
        <el-table-column prop="productcode" label="产品编码" min-width="160" show-overflow-tooltip />
        <el-table-column prop="goodsname" label="备品备件名称" min-width="150" show-overflow-tooltip />
        <el-table-column prop="size" label="规格型号" width="100" />
        <el-table-column prop="goodspackage" label="单位" width="60" />
        <el-table-column prop="stockNumber" label="现有库存数量" width="120" align="right">
          <template #default="{ row }">
            <el-tag :type="Number(row.stockNumber) > 5 ? 'success' : 'danger'" size="small">{{ row.stockNumber }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="avgPrice" label="平均价格" width="115" align="right">
          <template #default="{ row }">¥{{ Number(row.avgPrice || 0).toFixed(4) }}</template>
        </el-table-column>
        <el-table-column prop="stockAmount" label="库存金额" width="125" align="right">
          <template #default="{ row }">¥{{ Number(row.stockAmount || 0).toFixed(2) }}</template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="stockPage"
        v-model:page-size="stockLimit"
        :total="stockTotal"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        style="margin-top:10px;justify-content:flex-end"
        @current-change="loadStockRows"
        @size-change="loadStockRows"
      />
    </el-dialog>

    <!-- 明细查看弹窗 -->
    <el-dialog v-model="itemsVisible" :title="'申请单明细 #' + currentId" width="720px">
      <el-descriptions :column="2" border size="small" v-if="currentHead">
        <el-descriptions-item label="领用部门">{{ currentHead.customername }}</el-descriptions-item>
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
        <el-table-column label="出库价" width="100" align="right">
          <template #default="{ row }">{{ row.saleprice != null ? '¥' + Number(row.saleprice).toFixed(4) : '-' }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, type FormInstance } from 'element-plus'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import { Plus } from '@element-plus/icons-vue'
import { loadAllRequisition, loadRequisitionItems, addRequisition, deleteRequisition } from '@/api/requisition'
import { loadAllCustomerForSelect } from '@/api/customer'
import { loadAllGoodsForSelect, loadCurrentStockForOutbound } from '@/api/goods'
import { useAuthStore } from '@/stores/auth'
import AppPagination from '@/components/AppPagination.vue'
// v1.8.84 / P2-5：页面内 any 收敛为具名类型（写法沿用调拨页 transfer/index.vue）
import type { Requisition, RequisitionFormItem, RequisitionItem, RequisitionQuery, StockRow } from '@/types/requisition'
import type { Customer } from '@/types/customer'
import type { Goods as GoodsEntity } from '@/types/goods'

const authStore = useAuthStore()
// authStore.user 已是 User | null；原 `as any` 是为了读 customerid（User 上确无此字段，
// 部门用户绑定关系由后端返回），这里改为结构化窄化，只声明页面真正读到的字段。
const currentUser = computed(() => authStore.user as { customerid?: number | null } | null)
const isKeeper = computed(() => (authStore.permissions || []).includes('requisition:confirm'))
// 部门用户（已绑定领用部门且非库管员）：部门固定
const deptLocked = computed(() => !!currentUser.value?.customerid && !isKeeper.value)

const rows = ref<Requisition[]>([])
const total = ref(0)
const page = ref(1)
const limit = ref(10)
const loading = ref(false)
const sortProp = ref('')
const sortOrder = ref('')

const filters = reactive({ status: null as number | null })

const customers = ref<Customer[]>([])
const goodsList = ref<GoodsEntity[]>([])

const addVisible = ref(false)
const submitting = ref(false)
const form = reactive({ customerid: null as number | null, remark: '', items: [] as RequisitionFormItem[] })
const formRef = ref<FormInstance>()
const formRules = {
  customerid: [{ required: true, message: '请选择领用部门', trigger: 'change' }]
}

const goodsVisible = ref(false)
const goodsKey = ref('')
const itemsVisible = ref(false)
const currentId = ref(0)
const currentHead = ref<Requisition | null>(null)
const itemRows = ref<RequisitionItem[]>([])

/** 现有库存表（一行 = 一种物料，现有库存数量 = Σ入库 − Σ出库） */
const stockRows = ref<StockRow[]>([])
const stockLoading = ref(false)
const stockTotal = ref(0)
const stockPage = ref(1)
const stockLimit = ref(20)
const stockPageSum = computed(() =>
  stockRows.value.reduce((s: number, r: StockRow) => s + Number(r.stockNumber || 0), 0))

/** 载入现有库存表（仅库存 > 0） */
const loadStockRows = async () => {
  stockLoading.value = true
  try {
    const res = await loadCurrentStockForOutbound({
      keyword: goodsKey.value || undefined,
      page: stockPage.value,
      limit: stockLimit.value
    }) as unknown as { data?: StockRow[]; count?: number }
    stockRows.value = res.data ?? []
    stockTotal.value = res.count ?? 0
  } finally {
    stockLoading.value = false
  }
}

/**
 * 搜索框输入防抖：300ms 内的连续输入只发一次请求。
 * 注意：el-input 的 change 事件仅在「失焦 / 回车」时触发，输入过程中不会刷新，
 * 所以这里监听 input 事件（并保留回车与清空按钮的立即刷新）。
 */
let goodsSearchTimer: ReturnType<typeof setTimeout> | null = null
const onGoodsSearchInput = () => {
  if (goodsSearchTimer) {
    clearTimeout(goodsSearchTimer)
  }
  goodsSearchTimer = setTimeout(() => {
    stockPage.value = 1
    loadStockRows()
  }, 300)
}

function statusText(s: number) {
  return s === 0 ? '待确认' : s === 1 ? '已出库' : '已驳回'
}
function statusType(s: number): 'warning' | 'success' | 'danger' {
  return s === 0 ? 'warning' : s === 1 ? 'success' : 'danger'
}

async function reload() {
  loading.value = true
  try {
    // 排序字段（sortProp/sortOrder）是后端分页接口的额外约定，RequisitionQuery 未声明，
    // 故此处用交叉类型扩展而非退化为 any。
    const params: RequisitionQuery & { sortProp?: string; sortOrder?: string } =
      { page: page.value, limit: limit.value }
    if (filters.status !== null) params.status = filters.status
    if (sortProp.value) {
      params.sortProp = sortProp.value
      params.sortOrder = sortOrder.value
    }
    const res = await loadAllRequisition(params) as unknown as { data?: Requisition[]; count?: number; total?: number }
    rows.value = res.data || []
    total.value = res.count || res.total || 0
  } catch {
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
  }
}

function handleSort({ prop, order }: { prop: string; order: string | null }) {
  sortProp.value = prop
  sortOrder.value = order === 'ascending' ? 'asc' : order === 'descending' ? 'desc' : ''
  reload()
}

function handleAdd() {
  form.customerid = currentUser.value?.customerid || null
  form.remark = ''
  form.items = []
  addVisible.value = true
}

function openGoodsDialog() {
  goodsKey.value = ''
  goodsVisible.value = true
  stockPage.value = 1
  loadStockRows()
}

function pickGoods(row: StockRow) {
  if (form.items.some((i: RequisitionFormItem) => i.goodsid === row.goodsId)) {
    ElMessage.warning('该备件已在明细中')
    return
  }
  const g = goodsList.value.find((x: GoodsEntity) => x.id === row.goodsId)
  form.items.push({
    goodsid: row.goodsId,
    productcode: row.productcode,
    goodsname: row.goodsname,
    size: row.size,
    // 现有库存汇总口径（= 入库合计 − 出库合计）
    stock: Number(row.stockNumber || 0),
    saleprice: g ? g.price : null,
    number: 1,
    remark: ''
  })
  goodsVisible.value = false
}

function removeItem(row: RequisitionFormItem) {
  form.items = form.items.filter((i: RequisitionFormItem) => i.goodsid !== row.goodsid)
}

function resetForm() {
  form.customerid = null
  form.remark = ''
  form.items = []
}

async function submit() {
  // 表单验证（领用部门必选）
  try {
    await formRef.value?.validate()
  } catch { return }

  if (form.items.length === 0) {
    ElMessage.warning('请至少添加一项备件')
    return
  }
  // v1.8.75 / P1-2：formRef.validate() 已保证必填，此处再显式窄化一次，
  // 使 payload 的 customerid 在类型上收敛为 number（同时防止校验被绕过时提交 null）。
  if (form.customerid == null) {
    ElMessage.warning('请选择领用部门')
    return
  }
  if (form.items.some((i: RequisitionFormItem) => !i.number || i.number <= 0)) {
    ElMessage.warning('数量必须大于0')
    return
  }
  // 库存上限检查
  const overStock = form.items.filter((i: RequisitionFormItem) => i.number > (i.stock || 0))
  if (overStock.length > 0) {
    ElMessage.warning('以下备件数量超过库存：' + overStock.map((i: RequisitionFormItem) => i.goodsname).join('、'))
    return
  }
  submitting.value = true
  try {
    const payload = {
      customerid: form.customerid,
      remark: form.remark,
      items: form.items.map((i: RequisitionFormItem) => ({
        goodsid: i.goodsid,
        number: i.number,
        saleprice: i.saleprice,
        remark: i.remark
      }))
    }
    const res = await addRequisition(payload) as unknown as { code?: number; msg?: string }
    if (res.code === 200) {
      ElMessage.success('申请已提交，等待库管员确认')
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

async function openItems(row: Requisition) {
  currentId.value = row.id
  currentHead.value = row
  try {
    const res = await loadRequisitionItems(row.id) as unknown as { data?: RequisitionItem[] }
    itemRows.value = res.data || []
    itemsVisible.value = true
  } catch {
    ElMessage.error('加载明细失败')
  }
}

async function handleDelete(row: Requisition) {
  if (!await confirm('确认删除该申请单？')) return
  const res = await deleteRequisition(row.id) as unknown as { code?: number; msg?: string }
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
    console.warn('请购申请页加载部门/商品下拉失败:', e)
  }
  reload()
})
</script>

<style scoped>
.toolbar { margin-bottom: 12px; }
.items-toolbar { margin-bottom: 10px; display: flex; align-items: center; gap: 12px; }
.tip { color: var(--warning-color); font-size: 12px; }

/* v1.7.0 选货弹窗：物料聚合（现有库存汇总口径） */
.goods-tip { margin-bottom: 12px; }
.tip-text { font-size: 12px; color: var(--el-text-color-secondary, #909399); margin-top: 2px; }
.muted { color: var(--el-text-color-secondary, #909399); }
</style>
