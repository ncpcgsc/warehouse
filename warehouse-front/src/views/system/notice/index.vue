<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">公告管理</h1>
      <p class="page-header-desc">管理系统公告和通知</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="标题">
          <el-input v-model="searchParams.title" placeholder="标题" clearable />
        </el-form-item>
        <el-form-item label="操作人">
          <el-input v-model="searchParams.opername" placeholder="操作人" clearable />
        </el-form-item>
      </SearchForm>

      <CrudTable ref="tableRef" :load-api="loadAllNotice" :search-params="searchParams" @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="title" label="标题" />
        <el-table-column prop="opername" label="操作人" width="120" />
        <el-table-column prop="createtime" label="创建时间" width="160" />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="handleView(row)">查看</el-button>
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon> 添加
          </el-button>
          <el-button type="danger" :disabled="selectedRows.length === 0" @click="handleBatchDelete">
            <el-icon><Delete /></el-icon> 批量删除
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="600px" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-form-item label="标题" prop="title">
          <el-input v-model="formData.title" />
        </el-form-item>
        <el-form-item label="内容" prop="content">
          <el-input v-model="formData.content" type="textarea" :rows="6" />
        </el-form-item>
      </template>
    </CrudDialog>

    <el-dialog v-model="viewDialogVisible" title="公告详情" width="600px" class="notice-view-dialog">
      <div class="notice-view-header">
        <h3 class="notice-view-title">{{ viewNotice.title }}</h3>
        <div class="notice-view-meta">
          <el-icon><Clock /></el-icon>
          <span>{{ viewNotice.createtime }}</span>
          <span class="meta-divider">·</span>
          <el-icon><User /></el-icon>
          <span>{{ viewNotice.opername }}</span>
        </div>
      </div>
      <el-divider />
      <!-- v1.8.69 / P1-4：原为 v-html="viewNotice.content"（存储型 XSS：具备公告编辑权限的账号
           可注入脚本，所有查看公告的用户在同源下执行，可窃取 satoken Cookie、伪造写操作）。
           改为纯文本渲染 + pre-wrap 保留换行；本系统公告本就是纯文本（现场 sys_notice 无 HTML 内容），
           如确需富文本，必须先引入 DOMPurify 白名单净化并补入库侧校验，不得直接恢复 v-html。 -->
      <div class="notice-view-content">{{ viewNotice.content }}</div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { loadAllNotice, addNotice, updateNotice, deleteNotice, batchDeleteNotice } from '@/api/notice'

const tableRef = ref()
const dialogRef = ref()
const isEdit = ref(false)
const selectedRows = ref<any[]>([])
const viewDialogVisible = ref(false)
const viewNotice = ref<any>({})

const searchParams = reactive({ title: '', opername: '' })
const rules = { title: [{ required: true, message: '请输入标题', trigger: 'blur' }] }

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => { searchParams.title = ''; searchParams.opername = '' }
const handleSelectionChange = (rows: any[]) => { selectedRows.value = rows }
const handleAdd = () => { isEdit.value = false; dialogRef.value?.open({}, false) }
const handleEdit = (row: any) => { isEdit.value = true; dialogRef.value?.open(row, true) }
const handleView = (row: any) => { viewNotice.value = row; viewDialogVisible.value = true }
const handleSubmitApi = (data: any) => isEdit.value ? updateNotice(data) : addNotice(data)
const handleDelete = async (row: any) => {
  if (!await confirm('确认删除？')) return
  await deleteNotice(row.id)
  tableRef.value?.reload()
}
const handleBatchDelete = async () => {
  if (!await confirm(`确认删除 ${selectedRows.value.length} 条公告？`)) return
  const ids = selectedRows.value.map((r: any) => r.id)
  await batchDeleteNotice(ids)
  tableRef.value?.reload()
}
</script>

<style scoped>


.notice-view-header {
  padding: var(--spacing-sm) 0;
}

.notice-view-title {
  font-size: var(--font-size-xl);
  font-weight: 600;
  color: var(--text-primary);
  margin: 0 0 var(--spacing-sm);
}

.notice-view-meta {
  display: flex;
  align-items: center;
  gap: var(--spacing-xs);
  font-size: var(--font-size-sm);
  color: var(--text-secondary);
}

.meta-divider {
  margin: 0 var(--spacing-xs);
  color: var(--text-placeholder);
}

:deep(.el-divider) {
  margin: var(--spacing-md) 0;
}

.notice-view-content {
  line-height: 1.8;
  color: var(--text-regular);
  font-size: var(--font-size-base);
  /* v1.8.69 / P1-4：改为纯文本渲染后，用 pre-wrap 保留公告里的换行与缩进，
     避免「去掉 v-html 就丢格式」的观感回退。 */
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
