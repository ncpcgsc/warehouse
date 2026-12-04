<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">部门管理</h1>
      <p class="page-header-desc">维护领用部门及层级归属，供出库归属与报表统计使用</p>
    </div>
    <el-card>
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span style="font-weight: 600;">部门管理（领用部门）</span>
          <span style="font-size: 12px; color: var(--text-secondary, #909399);">
            数据源：客户档案（bus_customer），用于备品备件领用出库
          </span>
        </div>
      </template>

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
        <el-table-column prop="customername" label="部门名" min-width="140" />
        <el-table-column prop="connectionperson" label="联系人" width="120" />
        <el-table-column prop="phone" label="电话" width="130" />
        <el-table-column prop="telephone" label="座机" width="130" />
        <el-table-column prop="address" label="地址" min-width="160" show-overflow-tooltip />
        <el-table-column prop="email" label="邮箱" min-width="160" show-overflow-tooltip />
        <el-table-column label="可用" width="70">
          <template #default="{ row }">
            <el-tag :type="row.available === 1 ? 'success' : 'danger'" size="small">
              {{ row.available === 1 ? '是' : '否' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon> 添加部门
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="560px" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-form-item label="部门名" prop="customername">
          <el-input v-model="formData.customername" placeholder="请输入部门名" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="联系人">
              <el-input v-model="formData.connectionperson" placeholder="联系人" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="电话">
              <el-input v-model="formData.phone" placeholder="电话" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="座机">
              <el-input v-model="formData.telephone" placeholder="座机" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱">
              <el-input v-model="formData.email" placeholder="邮箱" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="地址">
          <el-input v-model="formData.address" placeholder="地址" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="邮编">
              <el-input v-model="formData.zip" placeholder="邮编" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="开户行">
              <el-input v-model="formData.bank" placeholder="开户行" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="银行账号">
              <el-input v-model="formData.account" placeholder="银行账号" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="传真">
          <el-input v-model="formData.fax" placeholder="传真" />
        </el-form-item>
        <el-form-item label="是否可用">
          <el-radio-group v-model="formData.available">
            <el-radio :value="1">是</el-radio>
            <el-radio :value="0">否</el-radio>
          </el-radio-group>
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
import {
  loadAllCustomer,
  addCustomer,
  updateCustomer,
  deleteCustomer
} from '@/api/customer'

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
  dialogRef.value?.open({ available: 1 }, false)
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
