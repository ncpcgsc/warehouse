<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">客户管理</h1>
      <p class="page-header-desc">维护领用部门（客户）档案与联系方式，出库时按部门归属扣减</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="部门名">
          <el-input v-model="searchParams.customername" placeholder="部门名" clearable />
        </el-form-item>
        <el-form-item label="联系人">
          <el-input v-model="searchParams.connectionperson" placeholder="联系人" clearable />
        </el-form-item>
        <el-form-item label="电话">
          <el-input v-model="searchParams.phone" placeholder="电话" clearable />
        </el-form-item>
      </SearchForm>

      <CrudTable ref="tableRef" :load-api="loadAllCustomer" :search-params="searchParams">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="customername" label="部门名" />
        <el-table-column prop="connectionperson" label="联系人" />
        <el-table-column prop="phone" label="电话" />
        <el-table-column prop="address" label="地址" />
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon> 添加
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="500px" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-form-item label="部门名" prop="customername">
          <el-input v-model="formData.customername" />
        </el-form-item>
        <el-form-item label="联系人" prop="connectionperson">
          <el-input v-model="formData.connectionperson" />
        </el-form-item>
        <el-form-item label="电话" prop="phone">
          <el-input v-model="formData.phone" />
        </el-form-item>
        <el-form-item label="地址" prop="address">
          <el-input v-model="formData.address" />
        </el-form-item>
      </template>
    </CrudDialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { loadAllCustomer, addCustomer, updateCustomer, deleteCustomer } from '@/api/customer'

const tableRef = ref()
const dialogRef = ref()
const isEdit = ref(false)

const searchParams = reactive({
  customername: '',
  connectionperson: '',
  phone: ''
})

const rules = {
  customername: [{ required: true, message: '请输入部门名', trigger: 'blur' }]
}

const handleSearch = () => {
  tableRef.value?.reload()
}

const handleReset = () => {
  searchParams.customername = ''
  searchParams.connectionperson = ''
  searchParams.phone = ''
}

const handleAdd = () => {
  isEdit.value = false
  dialogRef.value?.open({}, false)
}

const handleEdit = (row: any) => {
  isEdit.value = true
  dialogRef.value?.open(row, true)
}

const handleSubmitApi = async (data: any) => {
  if (isEdit.value) {
    return updateCustomer(data)
  } else {
    return addCustomer(data)
  }
}

const handleDelete = async (row: any) => {
  if (!await confirm('确认删除该部门？')) return
  await deleteCustomer(row.id)
  tableRef.value?.reload()
}
</script>

