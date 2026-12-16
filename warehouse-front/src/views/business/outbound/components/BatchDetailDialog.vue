<template>
  <el-dialog v-model="visible" :title="title" width="820px" append-to-body>
    <el-descriptions v-if="rows.length" :column="3" border size="small" style="margin-bottom:12px">
      <el-descriptions-item label="领用部门">{{ rows[0].customername || '-' }}</el-descriptions-item>
      <el-descriptions-item label="发货仓位">
        <span v-if="rows[0].deptname">{{ rows[0].deptname }}</span>
        <el-tag v-else size="small" type="info" effect="plain">自动分配</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="批次号">{{ rows[0].batchno }}</el-descriptions-item>
      <el-descriptions-item label="出库日期">{{ rows[0].salestime || '-' }}</el-descriptions-item>
      <el-descriptions-item label="出库人">{{ rows[0].operateperson || '-' }}</el-descriptions-item>
      <el-descriptions-item label="明细行数">{{ rows.length }}</el-descriptions-item>
    </el-descriptions>
    <el-table :data="rows" border size="small" show-summary :summary-method="detailSummary">
      <el-table-column prop="id" label="单据编号" width="180" show-overflow-tooltip />
      <el-table-column prop="goodsname" label="备品备件" min-width="130" />
      <el-table-column prop="size" label="规格型号" width="100" />
      <el-table-column prop="number" label="数量" width="90" align="right" />
      <el-table-column prop="saleprice" label="出库价" width="90" align="right" />
      <el-table-column label="金额" width="100" align="right">
        <template #default="{ row }">{{ (Number(row.number) * Number(row.saleprice || 0)).toFixed(2) }}</template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" min-width="90" show-overflow-tooltip />
    </el-table>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 出库批次汇总/明细弹窗（阶段 3：从 views/business/outbound/index.vue 抽出）。
 * 行为与原内联实现逐字一致：按批次号回查 → code===0 且有 data 才展示，否则提示"批次明细查询失败"。
 * 对外只暴露 open(batchno)。
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { loadOutboundBatch } from '@/api/outbound'
import type { OutboundBatchRow } from '@/types/outbound'

interface SummaryParam {
  columns: Array<{ label?: string }>
  data: OutboundBatchRow[]
}

const visible = ref(false)
const rows = ref<OutboundBatchRow[]>([])
const title = ref('出库批次明细')

const detailSummary = (param: SummaryParam) => {
  const { columns, data } = param
  return columns.map((col, i) => {
    if (i === 0) return '合计'
    if (col.label === '数量') return String(data.reduce((s, r) => s + Number(r.number || 0), 0))
    if (col.label === '金额') {
      return '¥' + data.reduce((s, r) => s + Number(r.number || 0) * Number(r.saleprice || 0), 0).toFixed(2)
    }
    return ''
  })
}

const open = async (batchno: string) => {
  const res = await loadOutboundBatch(batchno)
  const body = res as unknown as { code?: number; data?: OutboundBatchRow[] }
  if (body.code === 0 && body.data) {
    rows.value = body.data
    title.value = `出库批次明细（${batchno}）`
    visible.value = true
  } else {
    ElMessage.warning('批次明细查询失败')
  }
}

defineExpose({ open })
</script>
