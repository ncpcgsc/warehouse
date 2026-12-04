<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="860px"
    destroy-on-close
    @close="handleClose"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <!-- 步骤 1：上传 -->
    <div v-if="step === 'upload'">
      <div style="display: flex; gap: 12px; margin-bottom: 16px;">
        <el-button type="primary" plain @click="downloadTemplate">
          <el-icon><Download /></el-icon> 下载导入模板
        </el-button>
        <span style="color:#909399; font-size:13px; align-self:center;">
          表头必须与模板一致，支持 .xlsx / .xls
        </span>
      </div>
      <el-upload
        drag
        :auto-upload="false"
        :show-file-list="true"
        :limit="1"
        accept=".xlsx,.xls"
        :on-change="handleFileChange"
        :on-remove="() => { selectedFile = null }"
        style="width: 100%"
      >
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">
          将 Excel 文件拖到此处，或 <em>点击上传</em>
        </div>
      </el-upload>
      <div style="margin-top: 16px; text-align: right;">
        <el-button type="primary" :loading="parsing" :disabled="!selectedFile" @click="handleParse">
          解析并预览
        </el-button>
      </div>
    </div>

    <!-- 步骤 2：预览 / 编辑 -->
    <div v-else-if="step === 'preview'">
      <div style="margin-bottom: 12px; display:flex; justify-content:space-between; align-items:center;">
        <span style="color:#606266;">
          共 <b>{{ rows.length }}</b> 行，可点击单元格修改，确认后批量导入
        </span>
        <div>
          <el-button size="small" @click="backToUpload">重新上传</el-button>
          <el-button size="small" type="danger" plain @click="removeSelected">删除选中行</el-button>
        </div>
      </div>
      <el-table :data="rows" height="380" border size="small" @selection-change="onSelectionChange">
        <el-table-column type="selection" width="40" />
        <el-table-column type="index" label="#" width="50" :index="indexMethod" />
        <el-table-column
          v-for="(h, ci) in headers"
          :key="ci"
          :label="h"
          min-width="110"
        >
          <template #default="{ row }">
            <el-input
              v-model="row[ci]"
              size="small"
              :placeholder="h"
              :class="{ 'import-cell-invalid': isInvalidCell(row, ci) }"
            />
          </template>
        </el-table-column>
      </el-table>
      <div style="margin-top: 16px; text-align: right;">
        <el-button @click="backToUpload">取消</el-button>
        <el-button type="primary" :loading="importing" @click="handleImport">确认导入</el-button>
      </div>
    </div>

    <!-- 步骤 3：结果报告 -->
    <div v-else>
      <el-result :icon="report.success > 0 ? 'success' : 'error'" :title="reportMsg">
        <template #sub-title>
          <span style="color:var(--success-color);">成功 {{ report.success }} 条</span>
          <span style="margin:0 8px; color:var(--danger-color);">失败 {{ report.fail }} 条</span>
        </template>
        <template v-if="report.errors && report.errors.length" #extra>
          <el-table :data="report.errors" max-height="240" border size="small">
            <el-table-column prop="row" label="行号" width="70" />
            <el-table-column prop="msg" label="失败原因" min-width="200" />
          </el-table>
        </template>
        <template #extra>
          <div style="margin-top: 8px;">
            <el-button type="primary" @click="handleClose">完成</el-button>
          </div>
        </template>
      </el-result>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, UploadFilled } from '@element-plus/icons-vue'
import { parseExcel } from '@/api/file'
import { importProvider, exportProviderTemplate } from '@/api/provider'
import { importGoods, exportGoodsTemplate } from '@/api/goods'
import { downloadBlob } from '@/utils/download'

const props = defineProps<{
  modelValue: boolean
  mode: 'provider' | 'goods'
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'success'): void
}>()

const title = computed(() => props.mode === 'goods' ? '备品备件批量导入' : '供应商批量导入')

const step = ref<'upload' | 'preview' | 'report'>('upload')
const selectedFile = ref<File | null>(null)
const parsing = ref(false)
const importing = ref(false)
const headers = ref<string[]>([])
const rows = ref<any[]>([])
const selectedRows = ref<any[]>([])
const report = ref<{ success: number; fail: number; errors: any[] }>({ success: 0, fail: 0, errors: [] })
const reportMsg = ref('')

const indexMethod = (i: number) => i + 2

function handleFileChange(file: any) {
  selectedFile.value = file.raw
}

function isInvalidCell(row: any, ci: number) {
  if (props.mode === 'provider' && ci === 0) return !String(row[ci] || '').trim()
  if (props.mode === 'goods' && ci === 0) return !String(row[ci] || '').trim()
  return false
}

async function handleParse() {
  if (!selectedFile.value) return
  parsing.value = true
  try {
    const res: any = await parseExcel(selectedFile.value, props.mode)
    if (res.code === 0 && res.data) {
      headers.value = res.data.headers || []
      const rawRows: string[][] = res.data.rows || []
      rows.value = rawRows.map((r) => [...r])
      if (rows.value.length === 0) {
        ElMessage.warning('文件中没有可导入的数据行')
        return
      }
      step.value = 'preview'
    } else {
      ElMessage.error(res.msg || '解析失败')
    }
  } catch (e: any) {
    ElMessage.error(e.message || '解析失败')
  } finally {
    parsing.value = false
  }
}

function onSelectionChange(sel: any[]) {
  selectedRows.value = sel
}

function removeSelected() {
  if (selectedRows.value.length === 0) {
    ElMessage.warning('请先勾选要删除的行')
    return
  }
  const keep = rows.value.filter((r) => !selectedRows.value.includes(r))
  rows.value = keep
  selectedRows.value = []
}

function backToUpload() {
  step.value = 'upload'
  selectedFile.value = null
  rows.value = []
  headers.value = []
}

async function downloadTemplate() {
  try {
    // 响应拦截器对 responseType=blob 直接返回 Blob，此处断言为 Blob 消除 vue-tsc 类型误报
    const blob = (props.mode === 'goods'
      ? await exportGoodsTemplate()
      : await exportProviderTemplate()) as unknown as Blob
    downloadBlob(blob, props.mode === 'goods' ? '商品导入模板.xlsx' : '供应商导入模板.xlsx')
  } catch (e: any) {
    ElMessage.error(e.message || '模板下载失败')
  }
}

async function handleImport() {
  if (rows.value.length === 0) {
    ElMessage.warning('没有可导入的数据')
    return
  }
  importing.value = true
  try {
    const payload = { rows: rows.value.map((r) => headers.value.map((_, ci) => String(r[ci] ?? '').trim())) }
    const res: any = props.mode === 'goods' ? await importGoods(payload) : await importProvider(payload)
    if (res.code === 200) {
      report.value = res.data || { success: 0, fail: 0, errors: [] }
      reportMsg.value = res.msg || '导入完成'
      step.value = 'report'
      emit('success')
    } else {
      ElMessage.error(res.msg || '导入失败')
    }
  } catch (e: any) {
    ElMessage.error(e.message || '导入失败')
  } finally {
    importing.value = false
  }
}

function handleClose() {
  step.value = 'upload'
  selectedFile.value = null
  rows.value = []
  headers.value = []
  report.value = { success: 0, fail: 0, errors: [] }
  emit('update:modelValue', false)
}
</script>

<style scoped>
.import-cell-invalid :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px var(--danger-color) inset;
}
</style>