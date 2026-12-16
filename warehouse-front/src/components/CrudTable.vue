<template>
  <div class="crud-table">
    <div class="table-toolbar">
      <slot name="toolbar" />
    </div>
    <el-table
      ref="tableRef"
      :data="tableData"
      :border="true"
      :stripe="true"
      v-loading="loading"
      @selection-change="handleSelectionChange"
      class="data-table"
      style="width: 100%"
      empty-text=" "
    >
      <slot />
      <!-- UI 优化：统一空状态反馈（图标 + 主文案 + 引导副文案），覆盖全部复用本组件的列表页 -->
      <template #empty>
        <div class="table-empty-state">
          <div class="empty-illustration">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
              <polyline points="14 2 14 8 20 8" />
              <line x1="9" y1="13" x2="15" y2="13" />
              <line x1="9" y1="17" x2="13" y2="17" />
            </svg>
          </div>
          <p class="empty-title">暂无数据</p>
          <p class="empty-hint">试试调整筛选条件，或新增一条记录</p>
        </div>
      </template>
    </el-table>
    <div class="table-pagination">
      <el-pagination
        v-model:current-page="pagination.page"
        v-model:page-size="pagination.limit"
        :page-sizes="[10, 20, 50, 100]"
        :total="pagination.total"
        layout="total, sizes, prev, pager, next, jumper"
        @size-change="handleSizeChange"
        @current-change="handlePageChange"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { DataGridView } from '@/types/api'

const props = defineProps<{
  loadApi: (params: any) => Promise<any>
  searchParams?: Record<string, any>
  /** v1.8.59：可选默认每页条数；不传时保持历史默认 10 条，避免影响其余列表页 */
  defaultPageSize?: number
}>()

const emit = defineEmits(['selection-change'])

const tableRef = ref()
const tableData = ref<any[]>([])
const loading = ref(false)

/** 夹到后端 PaginationUtil.MAX_LIMIT(500)，非法值回落 10，防止前端传入越界分页 */
const normalizePageSize = (v?: number): number =>
  v != null && Number.isFinite(v) && v > 0 ? Math.min(Math.floor(v), 500) : 10

const pagination = reactive({
  page: 1,
  limit: normalizePageSize(props.defaultPageSize),
  total: 0
})

const selectedRows = ref<any[]>([])

const loadData = async () => {
  loading.value = true
  try {
    const params = {
      page: pagination.page,
      limit: pagination.limit,
      ...props.searchParams
    }
    const res: DataGridView = await props.loadApi(params)
    tableData.value = res.data || []
    pagination.total = res.count || 0
  } catch {
    ElMessage.error('数据加载失败，请重试')
    tableData.value = []
    pagination.total = 0
  } finally {
    loading.value = false
  }
}

const reload = () => {
  pagination.page = 1
  loadData()
}

const handlePageChange = () => {
  loadData()
}

const handleSizeChange = () => {
  pagination.page = 1
  loadData()
}

const handleSelectionChange = (rows: any[]) => {
  selectedRows.value = rows
  emit('selection-change', rows)
}

watch(() => props.searchParams, () => {
  reload()
}, { deep: true, immediate: true })

defineExpose({ reload, loadData, selectedRows, pagination })
</script>

<style scoped>
.crud-table {
  background: var(--bg-primary);
  border-radius: var(--border-radius-lg);
  overflow: hidden;
}

.table-toolbar {
  margin-bottom: var(--spacing-lg);
  display: flex;
  gap: var(--spacing-sm);
  flex-wrap: wrap;
  align-items: center;
  padding: var(--spacing-sm) 0;
}

.data-table {
  border-radius: var(--border-radius-md);
  overflow: hidden;
  transition: all var(--transition-base);
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
}

.data-table:hover {
  box-shadow: var(--shadow-md);
}

.table-pagination {
  margin-top: var(--spacing-lg);
  display: flex;
  justify-content: flex-end;
  padding: var(--spacing-md) 0;
  border-top: 1px solid var(--border-light);
}

:deep(.el-table__header-wrapper) {
  th {
    background-color: var(--bg-secondary) !important;
    color: var(--text-primary);
    font-weight: 600;
    font-size: var(--font-size-sm);
    padding: 14px 0;
    border-bottom: 2px solid rgba(var(--primary-rgb), 0.1);
  }
}

:deep(.el-table__body-wrapper) {
  .el-table__row {
    transition: all var(--transition-fast);

    &:hover > td {
      background-color: rgba(var(--primary-rgb), 0.04) !important;
    }

    td {
      padding: 12px 0;
      transition: background-color var(--transition-fast);
    }
  }
}

:deep(.el-table--striped .el-table__body tr.el-table__row--striped td) {
  background-color: var(--bg-tertiary);
}

:deep(.el-table--striped .el-table__body tr.el-table__row--striped:hover > td) {
  background-color: rgba(var(--primary-rgb), 0.06) !important;
}

:deep(.el-table--border) {
  border-color: var(--border-light);

  th.el-table__cell,
  td.el-table__cell {
    border-right-color: var(--border-light);
  }

  &::after,
  &::before {
    background-color: var(--border-light);
  }
}

:deep(.el-table__empty-block) {
  min-height: 240px;
  display: flex;
  align-items: center;
  justify-content: center;
}

/* UI 优化：完整空状态（覆盖所有复用本组件的列表页） */
.table-empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--spacing-lg) 0;
  animation: fadeInUp 0.35s ease;

  .empty-illustration {
    width: 72px;
    height: 72px;
    border-radius: 50%;
    display: flex;
    align-items: center;
    justify-content: center;
    background: linear-gradient(135deg, rgba(var(--primary-rgb), 0.1) 0%, rgba(var(--primary-rgb), 0.04) 100%);
    color: var(--primary-light);
    margin-bottom: var(--spacing-md);

    svg {
      width: 32px;
      height: 32px;
    }
  }

  .empty-title {
    font-size: var(--font-size-lg);
    font-weight: var(--font-weight-semibold);
    color: var(--text-regular);
    margin: 0 0 var(--spacing-xs);
  }

  .empty-hint {
    font-size: var(--font-size-sm);
    color: var(--text-placeholder);
    margin: 0;
  }
}
</style>
