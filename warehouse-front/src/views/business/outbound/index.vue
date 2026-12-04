<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">出库管理</h1>
      <p class="page-header-desc">登记备件出库并扣减库存，支持批量出库与选货回填</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="部门">
          <el-select v-model="searchParams.customerid" placeholder="全部" clearable filterable>
            <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="发货部门">
          <el-select v-model="searchParams.deptid" placeholder="全部" clearable filterable>
            <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="备品备件">
          <el-select v-model="searchParams.goodsid" placeholder="全部" clearable filterable>
            <el-option v-for="g in goodsList" :key="g.id" :label="`${g.goodsname}${g.providername ? ' (' + g.providername + ')' : ''}`" :value="g.id" />
          </el-select>
        </el-form-item>
      </SearchForm>

      <!-- v1.8.59：出库记录默认每页 100 条；选货弹窗独立分页不受影响 -->
      <CrudTable ref="tableRef" :load-api="loadAllOutbound" :search-params="searchParams" :default-page-size="100">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="单据编号" width="185" show-overflow-tooltip />
        <el-table-column prop="customername" label="部门" />
        <el-table-column label="发货部门" width="130">
          <template #default="{ row }">
            <span v-if="row.deptname">{{ row.deptname }}</span>
            <el-tag v-else size="small" type="info" effect="plain">仓储中心库</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="goodsname" label="备品备件" />
        <el-table-column prop="number" label="数量" width="80" />
        <el-table-column prop="saleprice" label="出库价" width="80" />
        <el-table-column prop="salestime" label="出库时间" width="160" />
        <el-table-column prop="operateperson" label="操作员" width="100" />
        <el-table-column prop="remark" label="备注" />
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="warning" link @click="handleBack(row)">退货</el-button>
            <el-button v-if="row.batchno" type="success" link @click="openBatchDetail(row.batchno)">批次</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="success" @click="openBatchDialog">
            <el-icon><Goods /></el-icon> 批量出库
          </el-button>
          <el-button type="success" @click="handleExportTemplate">
            <el-icon><Download /></el-icon> 模板
          </el-button>
          <el-upload
            :show-file-list="false"
            accept=".xlsx,.xls"
            :before-upload="(file: any) => { handleImportOutbound(file); return false }"
          >
            <el-button type="warning">
              <el-icon><Upload /></el-icon> 导入
            </el-button>
          </el-upload>
          <el-button type="primary" @click="handleExportOutbound">
            <el-icon><Download /></el-icon> 导出
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="500px" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-form-item label="部门" prop="customerid">
          <el-select v-model="formData.customerid" placeholder="选择部门" filterable>
            <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="发货部门">
          <el-select v-model="formData.deptid" placeholder="默认总库(中心仓)" clearable filterable>
            <!-- v1.8.11：固定「仓储中心库」选项（999999 虚拟仓不在 bus_customer 主数据中，须显式提供） -->
            <el-option label="仓储中心库" :value="999999" />
            <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
          <div class="dept-tip">
            默认总库(中心仓)：新增出库单自动发货部门 = 总库(中心仓)；<br />
            如需改发其它部门可手动选择，指定后严格从该部门出库，结存不足会直接报错
            （不回退到其它部门，避免账目失真）。
          </div>
        </el-form-item>
        <el-form-item label="备品备件" prop="goodsid">
          <div style="display:flex;gap:8px;width:100%">
            <el-input v-model="selectedGoodsLabel" readonly placeholder="点击选择备品备件" style="flex:1;cursor:pointer" @click="openGoodsDialog(formData)" />
            <el-button type="primary" @click="openGoodsDialog(formData)">选择</el-button>
          </div>
        </el-form-item>
        <el-form-item v-if="currentStock > 0" label="当前库存">
          <el-tag :type="currentStock <= 5 ? 'danger' : 'success'">{{ currentStock }} 件</el-tag>
        </el-form-item>
        <el-form-item label="出库数量" prop="number">
          <el-input-number v-model="formData.number" :min="0.0001" :max="999999999" :precision="4" />
          <span v-if="formData.number > 0 && formData.number > currentStock" style="color:var(--danger-color);font-size:12px;margin-left:8px">
            超出库存！当前库存 {{ currentStock }} 件
          </span>
        </el-form-item>
        <el-form-item label="出库价">
          <el-input :model-value="formData.saleprice != null ? Number(formData.saleprice).toFixed(6) : '选择备品备件后自动取加权入库价'" disabled />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="formData.remark" type="textarea" />
        </el-form-item>
      </template>
    </CrudDialog>

    <!-- 批量出库弹窗（v1.8.10）：同一领用部门一次出库多种商品 -->
    <el-dialog v-model="batchDialogVisible" title="批量出库（同一领用部门）" width="860px" :close-on-click-modal="false">
      <el-form :model="batchForm" label-width="80px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="领用部门" required>
              <el-select v-model="batchForm.customerid" placeholder="选择领用部门" filterable style="width:100%">
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="发货仓位">
              <el-select v-model="batchForm.deptid" placeholder="默认总库(中心仓)" clearable filterable style="width:100%">
                <!-- v1.8.11：固定「仓储中心库」选项 + 默认选中 -->
                <el-option label="仓储中心库" :value="999999" />
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="出库时间">
              <el-date-picker v-model="batchForm.salestime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" placeholder="默认当前时间" style="width:100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="整单备注">
              <el-input v-model="batchForm.remark" maxlength="255" placeholder="写入本批次每行出库单的备注（行级备注可覆盖）" />
            </el-form-item>
          </el-col>
        </el-row>
        <!-- v1.8.11：删除付款方式选项（后端默认落"现金"，报表期初排除口径不变） -->
        <div class="batch-dept-tip">
          发货仓位留空 = 自动分配（总库优先，不足级联其它仓位）；指定仓位后严格从该仓位出库，结存不足整批报错。
        </div>
      </el-form>

      <el-table :data="batchItems" border size="small" show-summary :summary-method="batchSummary">
        <el-table-column type="index" label="#" width="44" align="center" />
        <el-table-column label="备品备件" min-width="260">
          <template #default="{ row }">
            <!-- v1.8.11：商品由「现有库存选择框」弹窗多选填入，行内只读展示（含现有库存） -->
            <span v-if="row.goodsid" class="batch-size">{{ row.label || goodsLabelOf(row.goodsid) }}</span>
            <span v-else class="batch-size">尚未选择</span>
          </template>
        </el-table-column>
        <el-table-column label="规格型号" width="120">
          <template #default="{ row }">
            <span class="batch-size">{{ row.size || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="140">
          <template #default="{ row }">
            <el-input-number v-model="row.number" :min="0.0001" :precision="4" :controls="false" style="width:100%" placeholder=">0" />
          </template>
        </el-table-column>
        <el-table-column label="出库价" width="140">
          <template #default="{ row }">
            <el-input-number v-model="row.saleprice" :min="0" :precision="6" :controls="false" style="width:100%" placeholder="默认加权入库价" />
          </template>
        </el-table-column>
        <el-table-column label="金额" width="100" align="right">
          <template #default="{ row }">{{ lineAmount(row).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="70" align="center">
          <template #default="{ $index }">
            <el-button type="danger" link :disabled="batchItems.length <= 1" @click="batchItems.splice($index, 1)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-button type="primary" link style="margin-top:8px" @click="openBatchGoodsPicker">
        <el-icon><Plus /></el-icon> 选择商品（现有库存）
      </el-button>

      <template #footer>
        <span class="batch-total">合计金额：<b>¥{{ batchTotalAmount.toFixed(2) }}</b></span>
        <el-button @click="batchDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="batchSubmitting" @click="submitBatch">提交出库</el-button>
      </template>
    </el-dialog>

    <!-- 批量出库批次汇总/明细弹窗（v1.8.10） -->
    <el-dialog v-model="batchDetailVisible" :title="batchDetailTitle" width="820px" append-to-body>
      <el-descriptions v-if="batchDetailRows.length" :column="3" border size="small" style="margin-bottom:12px">
        <el-descriptions-item label="领用部门">{{ batchDetailRows[0].customername || '-' }}</el-descriptions-item>
        <el-descriptions-item label="发货仓位">
          <span v-if="batchDetailRows[0].deptname">{{ batchDetailRows[0].deptname }}</span>
          <el-tag v-else size="small" type="info" effect="plain">自动分配</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="批次号">{{ batchDetailRows[0].batchno }}</el-descriptions-item>
        <el-descriptions-item label="出库日期">{{ batchDetailRows[0].salestime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="出库人">{{ batchDetailRows[0].operateperson || '-' }}</el-descriptions-item>
        <el-descriptions-item label="明细行数">{{ batchDetailRows.length }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="batchDetailRows" border size="small" show-summary :summary-method="batchDetailSummary">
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

    <!-- 出库选货弹窗：现有库存汇总（入库/出库流水汇总口径）
         交互：单击行 = 切换选中（再次单击取消）｜双击行 = 选中并直接确认返回｜顶部「确认」按钮 = 带回归库表单 -->
    <el-dialog v-model="goodsDialogVisible" title="选择备品备件（现有库存 · 库存大于 0）" width="1000px" append-to-body>
      <el-alert type="info" :closable="false" class="goods-tip">
        <template #title>
          现有库存 {{ stockTotal }} 种物料 · 本页库存合计 {{ stockPageSum }} 件 · 已选 {{ selectedList.length }} 项<template v-if="lastSelected">（{{ lastSelected.label }}）</template>
        </template>
        <div class="tip-text">
          每行是一种物料的库存合计（现有库存数量 = 入库合计 − 出库合计）。<b>单击行</b>即选中（高亮），<b>再次单击</b>取消；多选互不影响、翻页保留。
          <b>双击行</b>可直接选中并返回出库表单；也可点顶部「确认」返回。<template v-if="goodsPickerMode === 'batch'">批量出库模式：<b>支持多选</b>，确认后逐行填入明细（已在明细中的自动跳过）。</template><template v-else>一次出库只能选 1 个物料。</template>
        </div>
      </el-alert>
      <div class="goods-dialog-actions">
        <el-button @click="goodsDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmGoodsSelection">确认</el-button>
      </div>
      <el-input
        v-model="goodsSearchKey"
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
        :row-class-name="stockRowClass"
        @row-click="handleStockSelect"
        @row-dblclick="handleStockDblClick"
      >
        <el-table-column label="" width="46" align="center">
          <template #default="{ row }">
            <span class="pick-mark" :class="{ 'pick-mark-on': isSelected(row) }">{{ isSelected(row) ? '✓' : '○' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="productcode" label="产品编码" min-width="160" show-overflow-tooltip />
        <el-table-column prop="goodsname" label="备品备件名称" min-width="150" show-overflow-tooltip />
        <el-table-column prop="size" label="规格型号" width="100" show-overflow-tooltip />
        <el-table-column prop="goodspackage" label="单位" width="60" />
        <el-table-column prop="stockNumber" label="现有库存数量" width="120" align="right">
          <template #default="{ row }">
            <el-tag :type="Number(row.stockNumber) > 5 ? 'success' : 'danger'" size="small">{{ row.stockNumber }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="avgPrice" label="加权入库均价" width="125" align="right">
          <template #default="{ row }">¥{{ Number(row.avgPrice || 0).toFixed(6) }}</template>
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

    <el-dialog v-model="backDialogVisible" title="出库退货" width="400px">
      <el-form :model="backForm" label-width="80px">
        <el-form-item label="退库数量">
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
import { loadAllOutbound, addOutbound, updateOutbound, deleteOutbound, importOutbound, exportOutbound, exportOutboundTemplate, addOutboundBatch, loadOutboundBatch } from '@/api/outbound'
import { addOutboundReturn } from '@/api/outboundReturn'
import { loadAllCustomerForSelect } from '@/api/customer'
import { loadAllGoodsForSelect, loadCurrentStockForOutbound } from '@/api/goods'
import { downloadBlob } from '@/utils/download'

const tableRef = ref()
const dialogRef = ref()
const isEdit = ref(false)
const customers = ref<any[]>([])
const goodsList = ref<any[]>([])
const backDialogVisible = ref(false)
const backForm = reactive({ id: 0, number: 1, remark: '' })

// 备品备件选择弹窗（v1.8.11：单条出库单选 / 批量出库多选，复用同一现有库存弹窗）
const goodsDialogVisible = ref(false)
const goodsSearchKey = ref('')
const currentFormData = ref<any>({})
const selectedGoodsLabel = ref('')
const currentStock = ref(0)
/** 弹窗模式：single=单条出库（单选返回表单）；batch=批量出库（多选逐行填入明细） */
const goodsPickerMode = ref<'single' | 'batch'>('single')

/** 现有库存表（一行 = 一种物料，现有库存数量 = Σ入库 − Σ出库） */
const stockRows = ref<any[]>([])
const stockLoading = ref(false)
const stockTotal = ref(0)
const stockPage = ref(1)
const stockLimit = ref(20)
const stockPageSum = computed(() =>
  stockRows.value.reduce((s: number, r: any) => s + Number(r.stockNumber || 0), 0))

/**
 * 弹窗内已选物料集合：**多选容器**（Map<goodsId, 选中项>）。
 * - 用 goodsId 作唯一键 → 各行选中状态互不影响；
 * - 每次变更整体替换新 Map（不可变更新）→ row-class-name / 标记列可靠重渲染；
 * - 翻页不清空（跨页选择保留），仅「打开弹窗」与「改变搜索词」时清空。
 */
const selectedMap = ref(new Map<number, { goodsId: number; label: string; stock: number; price: number | null }>())
const selectedList = computed(() => Array.from(selectedMap.value.values()))
const lastSelected = computed(() => selectedList.value[selectedList.value.length - 1] || null)
const isSelected = (row: any) => selectedMap.value.has(row.goodsId)

/** 载入现有库存表（入库记录按物料聚合，仅库存 > 0） */
const loadStockRows = async () => {
  stockLoading.value = true
  try {
    const res: any = await loadCurrentStockForOutbound({
      keyword: goodsSearchKey.value || undefined,
      page: stockPage.value,
      limit: stockLimit.value
    })
    stockRows.value = (res as any).data ?? []
    stockTotal.value = (res as any).count ?? 0
  } finally {
    stockLoading.value = false
  }
}

/**
 * 搜索框输入防抖：300ms 内的连续输入只发一次请求。
 * 注意：el-input 的 change 事件仅在「失焦 / 回车」时触发，输入过程中不会刷新，
 * 所以这里监听 input 事件（并保留回车与清空按钮的立即刷新）。
 */
let goodsSearchTimer: any = null
const onGoodsSearchInput = () => {
  if (goodsSearchTimer) {
    clearTimeout(goodsSearchTimer)
  }
  goodsSearchTimer = setTimeout(() => {
    stockPage.value = 1
    // 搜索条件变化后旧选择已不可见，视为新一次选择（避免"看不见却带着选中"）
    selectedMap.value = new Map()
    loadStockRows()
  }, 300)
}

const searchParams = reactive({ customerid: null as number | null, goodsid: null as number | null, deptid: null as number | null })

const rules = {
  customerid: [{ required: true, message: '请选择部门', trigger: 'change' }],
  goodsid: [{ required: true, message: '请选择备品备件', trigger: 'change' }],
  number: [{ required: true, message: '请输入数量', trigger: 'blur' }],
}

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => { searchParams.customerid = null; searchParams.goodsid = null; searchParams.deptid = null }

const openGoodsDialog = (formData?: any) => {
  // v1.8.11：带 formData = 单条出库（单选）；不带 = 批量出库（多选填明细）
  goodsPickerMode.value = formData ? 'single' : 'batch'
  currentFormData.value = formData || {}
  goodsSearchKey.value = ''
  stockPage.value = 1
  // 每次打开弹窗都是一次全新的选择
  selectedMap.value = new Map()
  goodsDialogVisible.value = true
  loadStockRows()
}

/** 批量出库：打开现有库存选择框（多选模式） */
const openBatchGoodsPicker = () => openGoodsDialog()

const buildPick = (row: any) => {
  const avgPrice = Number(row.avgPrice)
  return {
    goodsId: row.goodsId,
    label: (row.productcode ? row.productcode + ' - ' : '') + row.goodsname
      + '（现有库存 ' + row.stockNumber + '）',
    stock: Number(row.stockNumber || 0),
    // v1.8.58：选货接口已返回加权平均入库价，随选中项带入出库明细。
    price: row.avgPrice == null || !Number.isFinite(avgPrice) ? null : avgPrice
  }
}

/**
 * 行高亮：已选中的行加 goods-selected-row（背景 + 左侧色条 + 文字加粗）。
 * 用 computed 包一层函数作为 prop 下传，保证选中变化时 el-table 重算 row-class-name。
 */
const stockRowClass = computed(() => ({ row }: any) =>
  selectedMap.value.has(row.goodsId) ? 'goods-selected-row' : '')

/**
 * 单击行 = 切换选中（再次单击同一行取消）。
 * 纯选中动作：只改高亮与已选集合，**不写表单、不关弹窗、不提交**，因此绝不会误触发确认/提交。
 * 各项以 goodsId 为键独立记录，多选互不影响；翻页后仍在选中集合中（跨页保留）。
 */
const handleStockSelect = (row: any) => {
  const next = new Map(selectedMap.value)
  if (next.has(row.goodsId)) {
    next.delete(row.goodsId)
  } else {
    next.set(row.goodsId, buildPick(row))
  }
  selectedMap.value = next
}

/**
 * 双击行 = 选中并直接确认返回（兼容原有双击快捷方式）。
 * 浏览器双击会先派发两次 click 再派发 dblclick，此处用"整体替换为单选"覆盖掉
 * 单击产生的中间态（选中→取消），保证双击的最终结果唯一确定。
 */
const handleStockDblClick = (row: any) => {
  selectedMap.value = new Map([[row.goodsId, buildPick(row)]])
  confirmGoodsSelection()
}

/** 确认按钮：单条模式把唯一选中物料应用到出库表单；批量模式多选逐行填入明细（v1.8.11） */
const confirmGoodsSelection = () => {
  const list = selectedList.value
  if (list.length === 0) {
    ElMessage.warning('请先单击选择物料，再点「确认」')
    return
  }
  if (goodsPickerMode.value === 'batch') {
    let added = 0, skipped = 0
    for (const sel of list) {
      if (batchItems.value.some(r => r.goodsid === sel.goodsId)) { skipped++; continue }
      const g = goodsList.value.find((x: any) => x.id === sel.goodsId)
      // v1.8.58：优先用选货接口的加权平均入库价；无价格来源时回落档案价，仍允许逐行改写。
      const defaultPrice = sel.price ?? (g && g.price != null ? Number(g.price) : null)
      batchItems.value.push({
        goodsid: sel.goodsId,
        label: sel.label,
        stock: sel.stock,
        size: g?.size || '',
        number: null,
        saleprice: defaultPrice
      })
      added++
    }
    goodsDialogVisible.value = false
    ElMessage.success(`已添加 ${added} 行商品${skipped ? `（${skipped} 项已在明细中，自动跳过）` : ''}`)
    return
  }
  if (list.length > 1) {
    ElMessage.warning(`一次出库只能选择 1 个物料，当前已选 ${list.length} 项，请再次单击取消多余项`)
    return
  }
  const sel = list[0]
  currentFormData.value.goodsid = sel.goodsId
  selectedGoodsLabel.value = sel.label
  currentStock.value = sel.stock
  const g = goodsList.value.find((x: any) => x.id === sel.goodsId)
  // v1.8.58：单条出库同样优先用加权平均入库价，避免档案价为 NULL 时价格字段一直空白。
  const defaultPrice = sel.price ?? (g && g.price != null ? Number(g.price) : null)
  if (defaultPrice != null) {
    currentFormData.value.saleprice = defaultPrice
  }
  goodsDialogVisible.value = false
}

/** 总库(中心仓) ID —— 新增出库单时发货部门默认取该仓位 */
const CENTER_DEPT_ID = 999999

const handleEdit = async (row: any) => {
  isEdit.value = true
  const g = goodsList.value.find((x: any) => x.id === row.goodsid)
  selectedGoodsLabel.value = g ? (g.productcode ? g.productcode + ' - ' : '') + (g.goodsname || '') : ''
  currentStock.value = g ? (g.number || 0) : 0
  dialogRef.value?.open(row, true)
}

const handleSubmitApi = async (data: any) => {
  if (!isEdit.value && data.number > currentStock.value) {
    return { code: 500, msg: '库存不足！当前库存: ' + currentStock.value + ', 出库数量: ' + data.number }
  }
  return isEdit.value ? updateOutbound(data) : addOutbound(data)
}

// v1.8.33：导入改为「按月份覆盖」—— 会先清空本次数据涉及月份的全部历史出库单再写入。
// 这是破坏性操作，必须在真正提交前让用户确认，并把覆盖口径（月份 + 替换条数）如实回显。
const handleImportOutbound = async (file: File) => {
  try {
    await ElMessageBox.confirm(
      '导入前会先清空本次数据涉及月份的【全部出库单据】，再用文件内容整体替换。\n\n' +
      '请先确认文件最后一列「月份」填写正确（格式如 202604；留空则按出库时间自动推导）。' +
      '月份填错会导致其它月份的历史数据被清空。',
      '按月份导入：将覆盖同月份历史数据',
      { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '取消', dangerouslyUseHTMLString: false }
    )
  } catch {
    return
  }
  const res: any = await importOutbound(file)
  if (res && res.code === 200) {
    const d = res.data || {}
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

const handleExportOutbound = async () => {
  try {
    const cleanParams: Record<string, any> = {}
    for (const [k, v] of Object.entries(searchParams)) {
      if (v !== null && v !== undefined) cleanParams[k] = v
    }
    const blob: any = await exportOutbound(cleanParams)
    downloadBlob(blob, '出库数据.xlsx')
  } catch {
    ElMessage.error('导出失败，请重试')
  }
}

const handleExportTemplate = async () => {
  try {
    const blob: any = await exportOutboundTemplate()
    downloadBlob(blob, '出库数据导入模板.xlsx')
  } catch {}
}

const handleDelete = async (row: any) => {
  if (!await confirm('确认删除？删除后将同时删除该出库单的所有退库记录。')) return
  await deleteOutbound(row.id)
  tableRef.value?.reload()
}

const handleBack = (row: any) => {
  backForm.id = row.id
  backForm.number = 1
  backForm.remark = ''
  backDialogVisible.value = true
}

const handleBackSubmit = async () => {
  const res: any = await addOutboundReturn(backForm.id, backForm.number, backForm.remark)
  if (res.code === 200) {
    ElMessage.success('退库成功')
    backDialogVisible.value = false
    tableRef.value?.reload()
  }
}

// ---------- 批量出库（v1.8.10 / v1.8.11 商品改现有库存弹窗多选、删付款方式） ----------
interface BatchItem {
  goodsid: number | null
  label?: string
  stock?: number
  size: string
  number: number | null
  saleprice: number | null
}

const batchDialogVisible = ref(false)
const batchSubmitting = ref(false)
const batchForm = reactive({
  customerid: null as number | null,
  deptid: CENTER_DEPT_ID as number | null,
  salestime: '',
  remark: ''
})
const batchItems = ref<BatchItem[]>([])

/** 商品行只读展示文案（弹窗未带 label 时兜底从商品列表解析） */
const goodsLabelOf = (gid: any) => {
  const g = goodsList.value.find((x: any) => x.id === gid)
  return g ? (g.productcode ? g.productcode + ' - ' : '') + g.goodsname : `商品#${gid}`
}

const addBatchRow = () => {
  batchItems.value.push({ goodsid: null, size: '', number: null, saleprice: null })
}

const openBatchDialog = () => {
  // v1.8.11：发货仓位默认「仓储中心库」(999999)，下拉含同名固定选项
  batchForm.customerid = null
  batchForm.deptid = CENTER_DEPT_ID
  batchForm.salestime = ''
  batchForm.remark = ''
  batchItems.value = []
  batchDialogVisible.value = true
}

const lineAmount = (row: BatchItem) => Number(row.number || 0) * Number(row.saleprice || 0)
const batchTotalAmount = computed(() => batchItems.value.reduce((s, r) => s + lineAmount(r), 0))

/** 录入表合计（数量/金额列按出库价计） */
const batchSummary = (param: any) => {
  const { columns, data } = param
  return columns.map((col: any, i: number) => {
    if (i === 0) return '合计'
    if (col.label === '数量') return data.reduce((s: number, r: any) => s + Number(r.number || 0), 0)
    if (col.label === '金额') return '¥' + data.reduce((s: number, r: any) => s + Number(r.number || 0) * Number(r.saleprice || 0), 0).toFixed(2)
    return ''
  })
}

/** 批次明细表合计（出库价列名，口径同上） */
const batchDetailSummary = (param: any) => {
  const { columns, data } = param
  return columns.map((col: any, i: number) => {
    if (i === 0) return '合计'
    if (col.label === '数量') return data.reduce((s: number, r: any) => s + Number(r.number || 0), 0)
    if (col.label === '金额') return '¥' + data.reduce((s: number, r: any) => s + Number(r.number || 0) * Number(r.saleprice || 0), 0).toFixed(2)
    return ''
  })
}

const submitBatch = async () => {
  if (!batchForm.customerid) { ElMessage.warning('请选择领用部门'); return }
  const items = batchItems.value
  if (!items.length) { ElMessage.warning('请至少录入一行商品明细'); return }
  for (let i = 0; i < items.length; i++) {
    const r = items[i]
    if (!r.goodsid) { ElMessage.warning(`第 ${i + 1} 行：请选择备品备件`); return }
    if (!r.number || r.number <= 0) { ElMessage.warning(`第 ${i + 1} 行：数量必须大于 0`); return }
    if (r.saleprice != null && r.saleprice < 0) { ElMessage.warning(`第 ${i + 1} 行：出库价不能为负数`); return }
    // v1.8.58：既无加权入库价、又未手工填价时，禁止提交后报表金额静默记 0。
    if (r.saleprice == null) { ElMessage.warning(`第 ${i + 1} 行：未找到入库价，请填写出库价`); return }
  }
  batchSubmitting.value = true
  try {
    const res: any = await addOutboundBatch({
      customerid: batchForm.customerid!,
      deptid: batchForm.deptid || undefined,
      salestime: batchForm.salestime || undefined,
      remark: batchForm.remark || undefined,
      items: items.map(r => ({ goodsid: r.goodsid!, number: r.number!, saleprice: r.saleprice ?? undefined }))
    })
    if (res.code === 200) {
      batchDialogVisible.value = false
      ElMessage.success(`批量出库成功（${res.rows} 行，批次 ${res.batchno}）`)
      tableRef.value?.reload()
      await openBatchDetail(res.batchno)
    }
  } finally {
    batchSubmitting.value = false
  }
}

// ---------- 批次汇总/明细（v1.8.10） ----------
const batchDetailVisible = ref(false)
const batchDetailRows = ref<any[]>([])
const batchDetailTitle = ref('出库批次明细')

const openBatchDetail = async (batchno: string) => {
  const res: any = await loadOutboundBatch(batchno)
  if (res.code === 0 && res.data) {
    batchDetailRows.value = res.data
    batchDetailTitle.value = `出库批次明细（${batchno}）`
    batchDetailVisible.value = true
  } else {
    ElMessage.warning('批次明细查询失败')
  }
}

onMounted(async () => {
  try {
    const [cRes, gRes] = await Promise.all([loadAllCustomerForSelect(), loadAllGoodsForSelect()])
    customers.value = (cRes as any).data || []
    goodsList.value = (gRes as any).data || []
  } catch {}
})
</script>

<style scoped>
/* v1.4.8：发货部门选择项的说明文字 */
.dept-tip {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary, #909399);
}
/* v1.7.0 出库选货弹窗：物料聚合（现有库存汇总口径） */
.goods-tip { margin-bottom: 12px; }
/* v1.7.1：确认/取消按钮置顶（用户要求按钮在顶部） */
.goods-dialog-actions { display: flex; justify-content: flex-end; gap: 8px; margin-bottom: 10px; }
.tip-text { font-size: 12px; color: var(--el-text-color-secondary, #909399); margin-top: 2px; }
/* v1.7.1 选货弹窗：当前选中物料所在行高亮 */
/* v1.7.3：单击选中 —— 背景 + 左侧色条 + 文字加粗；hover 时仍保持可辨识 */
.goods-tip :deep(.el-alert__title) { font-weight: 600; }
.pick-mark { color: var(--el-text-color-placeholder, #c0c4cc); font-size: 15px; line-height: 1; }
.pick-mark-on { color: var(--el-color-primary, #409eff); font-weight: 700; }
:deep(.goods-selected-row) td {
  background-color: var(--el-color-primary-light-9, #ecf5ff) !important;
  font-weight: 600;
}
:deep(.goods-selected-row) td.el-table__cell:first-child {
  box-shadow: inset 3px 0 0 var(--el-color-primary, #409eff);
}
:deep(.goods-selected-row:hover) td {
  background-color: var(--el-color-primary-light-8, #d9ecff) !important;
}
/* v1.8.10 批量出库：规格只读文字 / 发货仓位说明 / 底部合计 */
.batch-size { color: var(--el-text-color-secondary, #909399); }
.batch-total { margin-right: auto; font-size: 13px; }
.batch-dept-tip {
  margin: 0 0 8px 80px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary, #909399);
}
</style>
