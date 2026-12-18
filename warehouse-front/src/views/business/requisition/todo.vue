<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">待办确认</h1>
      <p class="page-header-desc">各部门提交的出库申请在此确认，确认后自动生成出库并扣减库存</p>
    </div>
    <el-alert
      v-if="pendingCount > 0"
      :title="`当前有 ${pendingCount} 条待确认申请`"
      type="warning"
      :closable="false"
      show-icon
      style="margin-bottom:12px"
    />
    <el-card>
      <el-table :data="rows" border stripe v-loading="loading">
        <el-table-column prop="id" label="单号" width="80" />
        <el-table-column prop="customername" label="领用部门" />
        <el-table-column prop="applyuser" label="申请人" width="100" />
        <el-table-column prop="applytime" label="申请时间" width="160" />
        <el-table-column label="明细项数" width="90" align="center">
          <template #default="{ row }">{{ row.itemCount != null ? row.itemCount : '-' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" show-overflow-tooltip />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openItems(row)">查看明细</el-button>
            <template v-if="row.status === 0">
              <el-button type="success" link @click="handleConfirm(row)">确认出库</el-button>
              <el-button type="danger" link @click="handleReject(row)">驳回</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:page="page" v-model:limit="limit" :total="total" @change="reload" />
    </el-card>

    <!-- 明细查看弹窗 -->
    <el-dialog v-model="itemsVisible" :title="'申请单明细 #' + currentId" width="720px">
      <el-descriptions :column="2" border size="small" v-if="currentHead">
        <el-descriptions-item label="领用部门">{{ currentHead.customername }}</el-descriptions-item>
        <el-descriptions-item label="申请人">{{ currentHead.applyuser }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusType(currentHead.status)" size="small">{{ statusText(currentHead.status) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="处理人">{{ currentHead.operateperson || '-' }}</el-descriptions-item>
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
        <el-table-column prop="remark" label="备注" />
      </el-table>
      <template #footer v-if="currentHead && currentHead.status === 0">
        <el-button @click="itemsVisible = false">关闭</el-button>
        <el-button type="success" @click="handleConfirm(currentHead)">确认出库</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import { loadAllRequisition, loadRequisitionItems, loadItemsBatch, confirmRequisition, rejectRequisition } from '@/api/requisition'
import AppPagination from '@/components/AppPagination.vue'
// v1.8.84 / P2-5：页面内 any 收敛为具名类型（与请购申请页 apply.vue 共用同一套类型）
import type { Requisition, RequisitionItem } from '@/types/requisition'

/**
 * 待办列表行：在 {@link Requisition} 上多一列「明细项数」。
 *
 * <p>该列先以占位符 {@code '-'} 渲染，随后由 {@code loadItemsBatch} 一次性回填为数字，
 * 故类型为 {@code number | string}（模板用 {@code != null} 判断，不再额外区分）。
 */
interface TodoRow extends Requisition {
  itemCount: number | string
}

const rows = ref<TodoRow[]>([])
const total = ref(0)
const pendingCount = ref(0)
const page = ref(1)
const limit = ref(10)
const loading = ref(false)

const itemsVisible = ref(false)
const currentId = ref(0)
const currentHead = ref<Requisition | null>(null)
const itemRows = ref<RequisitionItem[]>([])

function statusText(s: number) {
  return s === 0 ? '待确认' : s === 1 ? '已出库' : '已驳回'
}
function statusType(s: number): 'warning' | 'success' | 'danger' {
  return s === 0 ? 'warning' : s === 1 ? 'success' : 'danger'
}

async function reload() {
  loading.value = true
  try {
    const res = await loadAllRequisition({ page: page.value, limit: limit.value, status: 0 }) as unknown as {
      data?: Requisition[]; count?: number; total?: number
    }
    rows.value = (res.data || []).map((r: Requisition) => ({ ...r, itemCount: '-' }))
    total.value = res.count || res.total || 0
    pendingCount.value = total.value
    // 批量获取各单明细项数（一次请求替代 N 次）
    const ids = rows.value.map((r: TodoRow) => r.id)
    if (ids.length > 0) {
      // 后端 loadItemsBatch 返回 { data: { 申请单ID: 明细数组 } }
      const batch = await loadItemsBatch(ids) as unknown as { data?: Record<string, RequisitionItem[]> }
      const map = batch.data || {}
      rows.value.forEach((r: TodoRow) => {
        r.itemCount = (map[r.id] || []).length
      })
    }
  } catch {
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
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

async function handleConfirm(row: Requisition) {
  if (!await confirm(`确认出库申请单 #${row.id}（${row.customername}）？确认后将生成出库并扣减库存。`, '确认出库')) return
  const res = await confirmRequisition(row.id) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已确认出库')
    itemsVisible.value = false
    reload()
  } else {
    ElMessage.error(res.msg || '确认失败')
  }
}

async function handleReject(row: Requisition) {
  const { value } = await ElMessageBox.prompt('请输入驳回原因', '驳回申请', {
    inputType: 'textarea',
    inputValidator: (v: string) => (v && v.trim().length > 0) || '驳回原因不能为空'
  }).catch(() => ({ value: '' }))
  if (!value) return
  const res = await rejectRequisition(row.id, value) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('已驳回')
    itemsVisible.value = false
    reload()
  } else {
    ElMessage.error(res.msg || '驳回失败')
  }
}

onMounted(reload)
</script>

<style scoped>
</style>
