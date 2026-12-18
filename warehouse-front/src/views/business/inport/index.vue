<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">入库管理</h1>
      <p class="page-header-desc">管理备品备件入库记录</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="供应商">
          <!-- v1.8.14：递归（子序列）+ 多关键词搜索 -->
          <el-select v-model="searchParams.providerid" placeholder="全部" clearable filterable :filter-method="searchProviderF.method">
            <el-option v-for="p in searchProviderF.options.value" :key="p.id" :label="p.providername" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="备品备件">
          <el-select v-model="searchParams.goodsid" placeholder="全部" clearable filterable>
            <el-option v-for="g in goodsList" :key="g.id" :label="g.goodsname" :value="g.id" />
          </el-select>
        </el-form-item>
      </SearchForm>

      <!-- v1.8.59：入库记录默认每页 100 条；用户仍可用分页器切换 10/20/50 -->
      <CrudTable ref="tableRef" :load-api="loadAllInport" :search-params="searchParams" :default-page-size="100">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="单据编号" width="185" show-overflow-tooltip />
        <el-table-column prop="providername" label="供应商" />
        <el-table-column prop="goodsname" label="备品备件" />
        <el-table-column prop="number" label="数量" width="80" />
        <el-table-column prop="inportprice" label="入库价" width="80" />
        <el-table-column prop="paytype" label="付款方式" width="100" />
        <el-table-column prop="inporttime" label="入库时间" width="160" />
        <el-table-column prop="operateperson" label="操作员" width="100" />
        <el-table-column prop="remark" label="备注" />
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.batchno" type="success" link @click="openBatchDetail(row.batchno)">批次</el-button>
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="warning" link @click="handleBack(row)">退货</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="success" @click="openBatchDialog">
            <el-icon><Goods /></el-icon> 多商品入库
          </el-button>
          <el-button type="success" @click="handleExportTemplate">
            <el-icon><Download /></el-icon> 模板
          </el-button>
          <el-upload
            :show-file-list="false"
            accept=".xlsx,.xls"
            :before-upload="(file: File) => { handleImportInport(file); return false }"
          >
            <el-button type="warning">
              <el-icon><Upload /></el-icon> 导入
            </el-button>
          </el-upload>
          <el-button type="primary" @click="handleExportInport">
            <el-icon><Download /></el-icon> 导出
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="500px" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-form-item label="供应商" prop="providerid">
          <!-- v1.8.14：递归（子序列）+ 多关键词搜索 -->
          <el-select v-model="formData.providerid" placeholder="选择供应商" filterable :filter-method="dlgProviderF.method">
            <el-option v-for="p in dlgProviderF.options.value" :key="p.id" :label="p.providername" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="备品备件" prop="goodsid">
          <div style="display:flex;gap:8px;width:100%">
            <el-input v-model="selectedGoodsLabel" readonly placeholder="点击选择备品备件" style="flex:1;cursor:pointer" @click="openGoodsDialog(formData)" />
            <el-button type="primary" @click="openGoodsDialog(formData)">选择</el-button>
          </div>
        </el-form-item>
        <el-form-item label="数量" prop="number">
          <el-input-number v-model="formData.number" :min="0.0001" :precision="4" />
        </el-form-item>
        <el-form-item label="入库价" prop="inportprice">
          <el-input-number v-model="formData.inportprice" :min="0" :precision="4" />
        </el-form-item>
        <!-- v1.8.11：删除付款方式选项（后端落库口径不变，报表期初排除 NULL 安全） -->
        <el-form-item label="备注">
          <el-input v-model="formData.remark" type="textarea" />
        </el-form-item>
      </template>
    </CrudDialog>

    <!-- v1.8.12：单条入库选货弹窗（共享组件 GoodsPickerDialog，前端分页 50/页） -->
    <GoodsPickerDialog v-model="goodsDialogVisible" mode="single" :goods="goodsList" @confirm="handleGoodsSelect" />

    <!-- 多商品入库弹窗（v1.8.9）：同一供应商一次入库多种商品 -->
    <el-dialog v-model="batchDialogVisible" title="多商品入库（同一供应商）" width="860px" :close-on-click-modal="false">
      <!-- v1.8.14：提交按钮置顶（底部 footer 保留合计金额 + 取消） -->
      <div style="display:flex;justify-content:flex-end;margin-bottom:4px">
        <el-button type="primary" :loading="batchSubmitting" @click="submitBatch">提交入库</el-button>
      </div>
      <el-form :model="batchForm" label-width="80px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="供应商" required>
              <!-- v1.8.14：递归（子序列）+ 多关键词搜索 -->
              <el-select v-model="batchForm.providerid" placeholder="选择供应商" filterable style="width:100%" :filter-method="batchProviderF.method">
                <el-option v-for="p in batchProviderF.options.value" :key="p.id" :label="p.providername" :value="p.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="入库时间">
              <el-date-picker v-model="batchForm.inporttime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" placeholder="默认当前时间" style="width:100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <!-- v1.8.11：删除付款方式选项（后端默认落"现金"，报表期初排除口径不变） -->
        <el-form-item label="整单备注">
          <el-input v-model="batchForm.remark" maxlength="255" placeholder="写入本批次每行入库单的备注" />
        </el-form-item>
      </el-form>

      <el-table :data="batchItems" border size="small" show-summary :summary-method="batchSummary">
        <el-table-column type="index" label="#" width="44" align="center" />
        <el-table-column label="备品备件" min-width="240">
          <template #default="{ row }">
            <!-- v1.8.11：商品改为弹窗多选（点上方「选择商品」按钮），行内只读展示 -->
            <span v-if="row.goodsid" class="batch-size">{{ row.label || goodsLabelOf(row.goodsid) }}</span>
            <span v-else class="batch-size">尚未选择</span>
          </template>
        </el-table-column>
        <el-table-column label="规格型号" width="130">
          <template #default="{ row }">
            <span class="batch-size">{{ row.size || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="150">
          <template #default="{ row }">
            <el-input-number v-model="row.number" :min="0.0001" :precision="4" :controls="false" style="width:100%" placeholder=">0" />
          </template>
        </el-table-column>
        <el-table-column label="入库价" width="150">
          <template #default="{ row }">
            <el-input-number v-model="row.inportprice" :min="0" :precision="4" :controls="false" style="width:100%" placeholder="0=赠品" />
          </template>
        </el-table-column>
        <el-table-column label="金额" width="110" align="right">
          <template #default="{ row }">{{ lineAmount(row).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="70" align="center">
          <template #default="{ $index }">
            <el-button type="danger" link :disabled="batchItems.length <= 1" @click="batchItems.splice($index, 1)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-button type="primary" link style="margin-top:8px" @click="openBatchPick">
        <el-icon><Plus /></el-icon> 选择商品（弹窗多选）
      </el-button>

      <template #footer>
        <span class="batch-total">合计金额：<b>¥{{ batchTotalAmount.toFixed(2) }}</b></span>
        <!-- v1.8.14：提交按钮已移至弹窗顶部 -->
        <el-button @click="batchDialogVisible = false">取消</el-button>
      </template>
    </el-dialog>

    <!-- v1.8.12：批量入库选货弹窗（与单条入库共用 GoodsPickerDialog，多选模式，翻页保留勾选） -->
    <GoodsPickerDialog v-model="batchPickVisible" mode="multiple" :goods="goodsList" @confirm="confirmBatchPick" />

    <!-- 批次汇总/明细弹窗（v1.8.9） -->
    <el-dialog v-model="batchDetailVisible" :title="batchDetailTitle" width="760px" append-to-body>
      <el-descriptions v-if="batchDetailRows.length" :column="3" border size="small" style="margin-bottom:12px">
        <el-descriptions-item label="供应商">{{ batchDetailRows[0].providername || '-' }}</el-descriptions-item>
        <el-descriptions-item label="批次号">{{ batchDetailRows[0].batchno }}</el-descriptions-item>
        <el-descriptions-item label="入库时间">{{ batchDetailRows[0].inporttime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="操作员">{{ batchDetailRows[0].operateperson || '-' }}</el-descriptions-item>
        <el-descriptions-item label="明细行数">{{ batchDetailRows.length }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="batchDetailRows" border size="small" show-summary :summary-method="batchSummary">
        <el-table-column prop="id" label="单据编号" width="180" show-overflow-tooltip />
        <el-table-column prop="goodsname" label="备品备件" min-width="130" />
        <el-table-column prop="size" label="规格型号" width="110" />
        <el-table-column prop="number" label="数量" width="90" align="right" />
        <el-table-column prop="inportprice" label="入库价" width="90" align="right" />
        <el-table-column label="金额" width="100" align="right">
          <template #default="{ row }">{{ (Number(row.number) * Number(row.inportprice || 0)).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="90" show-overflow-tooltip />
      </el-table>
    </el-dialog>

    <!-- 退货弹窗 -->
    <el-dialog v-model="backDialogVisible" title="退货" width="400px">
      <el-form :model="backForm" label-width="80px">
        <el-form-item label="退货数量">
          <el-input-number v-model="backForm.number" :min="0.0001" :precision="4" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="backForm.remark" type="textarea" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="backDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleBackSubmit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import { Plus, Upload, Download, Goods } from '@element-plus/icons-vue'
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import GoodsPickerDialog from '@/components/GoodsPickerDialog.vue'
import { loadAllInport, addInport, updateInport, deleteInport, importInport, exportInport, exportInportTemplate, addInportBatch, loadInportBatch } from '@/api/inport'
import { addOutport } from '@/api/outport'
import { loadAllProviderForSelect } from '@/api/provider'
import { loadAllGoodsForSelect } from '@/api/goods'
import { downloadBlob } from '@/utils/download'
// v1.8.84 / P2-5：页面内宽松类型收敛为具名类型（与出库页 outbound/index.vue 同一套写法）
import type { Inport, InportBatchResult, InportBatchRow, InportFormModel, InportImportData, InportPayload, InportQuery } from '@/types/inport'
import type { Provider } from '@/types/provider'
import type { Goods as GoodsEntity } from '@/types/goods'

const tableRef = ref()
const dialogRef = ref()
const isEdit = ref(false)
const providers = ref<Provider[]>([])
const goodsList = ref<GoodsEntity[]>([])
const backDialogVisible = ref(false)
const backForm = reactive({ id: 0, number: 1, remark: '' })

// ---------- 供应商递归搜索（v1.8.14） ----------
/**
 * 递归（子序列）匹配：关键词的每个字符按顺序出现在名称中即可命中，
 * 如「廊环」命中「廊坊西环环保科技有限公司」（默认 filter 只支持连续包含）。
 * 支持空格分隔多关键词 AND 过滤；不区分大小写。
 */
const fuzzyMatch = (name: string | undefined | null, query: string): boolean => {
  if (!query || !query.trim()) return true
  const text = (name || '').toLowerCase()
  return query.toLowerCase().split(/\s+/).every(kw => {
    let i = 0
    for (const ch of text) {
      if (ch === kw[i]) i++
      if (i === kw.length) return true
    }
    return i === kw.length
  })
}

/** 每个下拉独立过滤状态（避免共享 key 导致未输入的下拉残留过滤） */
const makeProviderFilter = () => {
  const key = ref('')
  return {
    key,
    options: computed(() => providers.value.filter((p: Provider) => fuzzyMatch(p.providername, key.value))),
    method: (q: string) => { key.value = q }
  }
}
const searchProviderF = makeProviderFilter()
const dlgProviderF = makeProviderFilter()
const batchProviderF = makeProviderFilter()

// 备品备件选择弹窗（v1.8.12 换用共享组件 GoodsPickerDialog，搜索/分页/选择逻辑全部内聚组件内）
const goodsDialogVisible = ref(false)
const currentFormData = ref<InportFormModel>({})
const selectedGoodsLabel = ref('')

const searchParams = reactive({ providerid: null as number | null, goodsid: null as number | null })

const rules = {
  providerid: [{ required: true, message: '请选择供应商', trigger: 'change' }],
  goodsid: [{ required: true, message: '请选择备品备件', trigger: 'change' }],
  number: [{ required: true, message: '请输入数量', trigger: 'blur' }],
  inportprice: [{ required: true, message: '请输入入库价', trigger: 'blur' }]
}

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => { searchParams.providerid = null; searchParams.goodsid = null }

const openGoodsDialog = (formData: InportFormModel) => {
  currentFormData.value = formData
  goodsDialogVisible.value = true
}

const handleGoodsSelect = (row: GoodsEntity) => {
  currentFormData.value.goodsid = row.id
  selectedGoodsLabel.value = (row.productcode ? row.productcode + ' - ' : '') + row.goodsname
  if (!currentFormData.value.inportprice && row.price != null) {
    currentFormData.value.inportprice = row.price
  }
  goodsDialogVisible.value = false
}

const handleEdit = (row: Inport) => {
  isEdit.value = true
  const g = goodsList.value.find((x: GoodsEntity) => x.id === row.goodsid)
  selectedGoodsLabel.value = g ? (g.productcode ? g.productcode + ' - ' : '') + (g.goodsname || '') : ''
  dialogRef.value?.open(row, true)
}

const handleSubmitApi = (data: InportFormModel) => {
  const payload = data as InportPayload
  return isEdit.value ? updateInport(payload) : addInport(payload)
}

// v1.8.33：导入改为「按月份覆盖」—— 会先清空本次数据涉及月份的全部历史入库单再写入。
// 这是破坏性操作，必须在真正提交前让用户确认，并把覆盖口径（月份 + 替换条数）如实回显。
const handleImportInport = async (file: File) => {
  try {
    await ElMessageBox.confirm(
      '导入前会先清空本次数据涉及月份的【全部入库单据】，再用文件内容整体替换。\n\n' +
      '请先确认文件最后一列「月份」填写正确（格式如 202604；留空则按入库时间自动推导）。' +
      '月份填错会导致其它月份的历史数据被清空。',
      '按月份导入：将覆盖同月份历史数据',
      { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '取消', dangerouslyUseHTMLString: false }
    )
  } catch {
    return
  }
  const res = (await importInport(file)) as unknown as { code?: number; msg?: string; data?: InportImportData }
  if (res && res.code === 200) {
    const d = res.data || ({} as InportImportData)
    if (d.fail > 0) {
      ElMessage.warning(res.msg || '部分数据导入失败')
    } else {
      const months = Array.isArray(d.months) && d.months.length ? d.months.join('、') : ''
      const purged = Number(d.purged) || 0
      ElMessage.success(
        '导入成功' +
        (months ? `（覆盖月份：${months}）` : '') +
        (purged > 0 ? `，替换历史数据 ${purged} 条` : '')
      )
    }
    tableRef.value?.reload()
  }
}

const handleExportInport = async () => {
  try {
    const cleanParams: Record<string, unknown> = {}
    for (const [k, v] of Object.entries(searchParams)) {
      if (v !== null && v !== undefined) cleanParams[k] = v
    }
    const blob = (await exportInport(cleanParams as InportQuery)) as unknown as Blob
    downloadBlob(blob, '入库数据.xlsx')
  } catch {
    ElMessage.error('导出失败，请重试')
  }
}

const handleExportTemplate = async () => {
  try {
    const blob = (await exportInportTemplate()) as unknown as Blob
    downloadBlob(blob, '入库数据导入模板.xlsx')
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch，异常对象被丢弃，排障时无从定位。
    // 全局响应拦截器已统一弹错误提示，这里只补诊断日志，不改变 UI 行为。
    console.warn('下载入库导入模板失败:', e)
  }
}

const handleDelete = async (row: Inport) => {
  if (!await confirm('确认删除？删除后将同时删除该入库单的所有退货记录。')) return
  await deleteInport(row.id)
  tableRef.value?.reload()
}

const handleBack = (row: Inport) => {
  backForm.id = row.id
  backForm.number = 1
  backForm.remark = ''
  backDialogVisible.value = true
}

const handleBackSubmit = async () => {
  const res = (await addOutport(backForm.id, backForm.number, backForm.remark)) as unknown as { code?: number }
  if (res.code === 200) {
    ElMessage.success('退货成功')
    backDialogVisible.value = false
    tableRef.value?.reload()
  }
}

// ---------- 多商品入库（v1.8.9 / v1.8.11 商品改弹窗多选） ----------
interface BatchItem {
  goodsid: number | null
  label?: string
  size: string
  number: number | null
  inportprice: number | null
}

const batchDialogVisible = ref(false)
const batchSubmitting = ref(false)
const batchForm = reactive({
  providerid: null as number | null,
  inporttime: '',
  remark: ''
})
const batchItems = ref<BatchItem[]>([])

/** 商品行只读展示文案 */
const goodsLabelOf = (gid: number | null) => {
  const g = goodsList.value.find((x: GoodsEntity) => x.id === gid)
  return g ? (g.productcode ? g.productcode + ' - ' : '') + g.goodsname : `商品#${gid}`
}

const addBatchRow = () => {
  batchItems.value.push({ goodsid: null, size: '', number: null, inportprice: null })
}

const openBatchDialog = () => {
  batchForm.providerid = null
  batchForm.inporttime = ''
  batchForm.remark = ''
  batchItems.value = []
  batchDialogVisible.value = true
}

// ---------- 批量入库商品选择（v1.8.12 换用共享组件，确认回调接收勾选行数组） ----------
const batchPickVisible = ref(false)

const openBatchPick = () => {
  batchPickVisible.value = true
}

const confirmBatchPick = (rows: GoodsEntity[]) => {
  if (!rows.length) return
  let added = 0, skipped = 0
  for (const g of rows) {
    if (batchItems.value.some(r => r.goodsid === g.id)) { skipped++; continue }
    batchItems.value.push({
      goodsid: g.id,
      label: (g.productcode ? g.productcode + ' - ' : '') + g.goodsname,
      size: g.size || '',
      number: null,
      // 单价默认带出商品档案价，允许逐行改写
      inportprice: g.price != null ? Number(g.price) : null
    })
    added++
  }
  batchPickVisible.value = false
  ElMessage.success(`已添加 ${added} 行商品${skipped ? `（${skipped} 项已在明细中，自动跳过）` : ''}`)
}

const lineAmount = (row: BatchItem) => Number(row.number || 0) * Number(row.inportprice || 0)
const batchTotalAmount = computed(() => batchItems.value.reduce((s, r) => s + lineAmount(r), 0))

/** 合计行入参：录入表（BatchItem）与批次明细表（InportBatchRow）共用，只读「数量 / 入库价」两列 */
interface SummaryRow {
  number?: number | null
  inportprice?: number | null
}

const batchSummary = (param: { columns: Array<{ label?: string }>; data: SummaryRow[] }) => {
  const { columns, data } = param
  return columns.map((col, i) => {
    if (i === 0) return '合计'
    if (col.label === '数量') return String(data.reduce((s: number, r: SummaryRow) => s + Number(r.number || 0), 0))
    if (col.label === '金额') return '¥' + data.reduce((s: number, r: SummaryRow) => s + Number(r.number || 0) * Number(r.inportprice || 0), 0).toFixed(2)
    return ''
  })
}

const submitBatch = async () => {
  if (!batchForm.providerid) { ElMessage.warning('请选择供应商'); return }
  const items = batchItems.value
  if (!items.length) { ElMessage.warning('请至少录入一行商品明细'); return }
  for (let i = 0; i < items.length; i++) {
    const r = items[i]
    if (!r.goodsid) { ElMessage.warning(`第 ${i + 1} 行：请选择备品备件`); return }
    if (!r.number || r.number <= 0) { ElMessage.warning(`第 ${i + 1} 行：数量必须大于 0`); return }
    if (r.inportprice != null && r.inportprice < 0) { ElMessage.warning(`第 ${i + 1} 行：入库价不能为负数`); return }
  }
  batchSubmitting.value = true
  try {
    const res = (await addInportBatch({
      providerid: batchForm.providerid!,
      inporttime: batchForm.inporttime || undefined,
      remark: batchForm.remark || undefined,
      items: items.map(r => ({ goodsid: r.goodsid!, number: r.number!, inportprice: r.inportprice ?? undefined }))
    })) as unknown as InportBatchResult
    if (res.code === 200) {
      batchDialogVisible.value = false
      ElMessage.success(`多商品入库成功（${res.rows} 行，批次 ${res.batchno}）`)
      tableRef.value?.reload()
      await openBatchDetail(res.batchno)
    }
  } finally {
    batchSubmitting.value = false
  }
}

// ---------- 批次汇总/明细（v1.8.9） ----------
const batchDetailVisible = ref(false)
const batchDetailRows = ref<InportBatchRow[]>([])
const batchDetailTitle = ref('入库批次明细')

const openBatchDetail = async (batchno: string) => {
  const res = (await loadInportBatch(batchno)) as unknown as { code?: number; data?: InportBatchRow[] }
  if (res.code === 0 && res.data) {
    batchDetailRows.value = res.data
    batchDetailTitle.value = `入库批次明细（${batchno}）`
    batchDetailVisible.value = true
  } else {
    ElMessage.warning('批次明细查询失败')
  }
}

onMounted(async () => {
  try {
    const [pRes, gRes] = await Promise.all([loadAllProviderForSelect(), loadAllGoodsForSelect()])
    providers.value = (pRes as unknown as { data?: Provider[] }).data || []
    goodsList.value = (gRes as unknown as { data?: GoodsEntity[] }).data || []
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。下拉数据加载失败时页面仍可用（表格不受影响），
    // 故不额外弹窗，仅补诊断日志便于定位是哪个接口挂了。
    console.warn('入库页加载供应商/商品下拉失败:', e)
  }
})
</script>

<style scoped>
.batch-size {
  color: var(--text-secondary, #6b7280);
  font-size: 12px;
}
.batch-total {
  float: left;
  line-height: 32px;
  color: var(--text-secondary, #6b7280);
  font-size: 13px;
}
.batch-total b {
  color: var(--danger-color, #ef4444);
  font-size: 15px;
}
</style>
