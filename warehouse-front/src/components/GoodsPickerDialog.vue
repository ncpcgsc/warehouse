<template>
  <el-dialog
    v-model="visible"
    :title="mode === 'multiple' ? '选择备品备件（可多选）' : '选择备品备件'"
    width="720px"
    append-to-body
    @open="handleOpen"
  >
    <!-- v1.8.17：确认按钮置顶（footer 保留已选计数 + 取消），同 v1.8.14 提交入库置顶模式 -->
    <div v-if="mode === 'multiple'" style="display:flex;justify-content:flex-end;margin-bottom:8px">
      <el-button type="primary" :disabled="!selection.length" @click="handleConfirm">确认添加</el-button>
    </div>
    <el-input v-model="searchKey" placeholder="搜索名称 / 产品编码 / 规格" clearable style="margin-bottom:12px" />
    <el-table
      :data="pageRows"
      border
      stripe
      max-height="380"
      :row-key="(row: any) => row.id"
      :highlight-current-row="mode === 'single'"
      :style="mode === 'single' ? 'cursor:pointer' : ''"
      @row-click="onRowClick"
      @selection-change="handleSelectionChange"
    >
      <el-table-column v-if="mode === 'multiple'" type="selection" width="46" reserve-selection />
      <el-table-column prop="productcode" label="产品编码" width="180" show-overflow-tooltip />
      <el-table-column prop="goodsname" label="备品备件名称" min-width="150" show-overflow-tooltip />
      <el-table-column prop="size" label="规格型号" width="120" show-overflow-tooltip />
      <el-table-column prop="goodspackage" label="单位" width="70" />
      <el-table-column prop="price" label="档案价" width="100" align="right">
        <template #default="{ row }">{{ row.price != null ? '¥' + Number(row.price).toFixed(4) : '-' }}</template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="currentPage"
      :page-size="pageSize"
      :total="filteredList.length"
      layout="total, prev, pager, next, jumper"
      style="margin-top:12px;justify-content:flex-end"
    />

    <template v-if="mode === 'multiple'" #footer>
      <span style="margin-right:auto;font-size:13px">已选 {{ selection.length }} 项</span>
      <el-button @click="visible = false">取消</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 备品备件选择弹窗（v1.8.12）：单条入库与多商品入库共用组件。
 *
 * 性能要点：数据源（约 2774 行商品档案）在前端按 50 行/页分页渲染，
 * 仅当前页参与 DOM 渲染，打开与搜索均不再全量建行；
 * 搜索过滤（名称/编码/规格）与翻页保留勾选（reserve-selection）。
 */
import { ref, computed, watch } from 'vue'

const props = withDefaults(defineProps<{
  modelValue: boolean
  /** 商品档案全量数据（由调用方经 /goods/loadAllGoodsForSelect 加载一次） */
  goods: any[]
  /** single：点行即选即返；multiple：勾选后确认返回 */
  mode?: 'single' | 'multiple'
}>(), { mode: 'single' })

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** single 模式返回单行；multiple 模式返回勾选行数组 */
  (e: 'confirm', payload: any): void
}>()

const PAGE_SIZE = 50
const pageSize = PAGE_SIZE
const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})

const searchKey = ref('')
const currentPage = ref(1)
const selection = ref<any[]>([])

const filteredList = computed(() => {
  const key = searchKey.value.toLowerCase().trim()
  if (!key) return props.goods
  return props.goods.filter((g: any) =>
    (g.goodsname && g.goodsname.toLowerCase().includes(key)) ||
    (g.productcode && g.productcode.toLowerCase().includes(key)) ||
    (g.size && g.size.toLowerCase().includes(key))
  )
})

const pageRows = computed(() => {
  const start = (currentPage.value - 1) * pageSize
  return filteredList.value.slice(start, start + pageSize)
})

// 搜索关键词变化时回到第一页
watch(searchKey, () => { currentPage.value = 1 })

const handleOpen = () => {
  searchKey.value = ''
  currentPage.value = 1
  selection.value = []
}

const handleRowClick = (row: any) => {
  emit('confirm', row)
  visible.value = false
}

/** 行点击统一入口：仅单选模式响应（多选模式靠勾选框） */
const onRowClick = (row: any) => {
  if (props.mode === 'single') handleRowClick(row)
}

const handleSelectionChange = (rows: any[]) => {
  selection.value = rows
}

const handleConfirm = () => {
  if (!selection.value.length) return
  emit('confirm', selection.value)
  visible.value = false
}
</script>
