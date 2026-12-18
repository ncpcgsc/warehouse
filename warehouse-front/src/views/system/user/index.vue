<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">用户管理</h1>
      <p class="page-header-desc">管理系统用户账号和权限</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="用户名">
          <el-input v-model="searchParams.name" placeholder="用户名" clearable />
        </el-form-item>
        <el-form-item label="地址">
          <el-input v-model="searchParams.address" placeholder="地址" clearable />
        </el-form-item>
        <el-form-item label="部门">
          <el-tree-select v-model="searchParams.deptid" :data="deptTree" :props="{ label: 'title', value: 'id', children: 'children' }" placeholder="全部" clearable filterable check-strictly />
        </el-form-item>
      </SearchForm>

      <CrudTable ref="tableRef" :load-api="loadAllUser" :search-params="searchParams">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column label="头像" width="60">
          <template #default="{ row }">
            <el-avatar :size="36" :src="row.imgpath ? getImageUrl(row.imgpath) : ''" />
          </template>
        </el-table-column>
        <el-table-column prop="name" label="姓名" />
        <el-table-column prop="loginname" label="登录名" />
        <el-table-column prop="deptname" label="部门" />
        <el-table-column prop="leadername" label="直属领导" />
        <el-table-column prop="address" label="地址" />
        <el-table-column label="性别" width="60">
          <template #default="{ row }">{{ row.sex === 1 ? '男' : '女' }}</template>
        </el-table-column>
        <el-table-column label="可用" width="60">
          <template #default="{ row }">
            <el-tag :type="row.available === 1 ? 'success' : 'danger'" size="small">
              {{ row.available === 1 ? '是' : '否' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="ordernum" label="排序" width="60" />
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="warning" link @click="handleResetPwd(row)">重置密码</el-button>
            <el-button type="success" link @click="handleAssignRole(row)">分配角色</el-button>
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

    <!-- 添加/编辑弹窗 -->
    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="userRules" width="600px" @success="tableRef?.reload()">
      <template #default="{ formData, isEdit: editMode }">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="姓名" prop="name">
              <el-input v-model="formData.name" @blur="handleNameChange(formData)" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="登录名" prop="loginname">
              <el-input v-model="formData.loginname" :disabled="editMode" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="部门" prop="deptid">
              <el-tree-select v-model="formData.deptid" :data="deptTree" :props="{ label: 'title', value: 'id', children: 'children' }" placeholder="选择部门" clearable filterable check-strictly />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="直属领导" prop="mgr">
              <el-select v-model="formData.mgr" placeholder="选择领导" clearable filterable>
                <el-option v-for="u in deptUsers" :key="u.id" :label="u.name" :value="u.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="所属领用部门" prop="customerid">
              <el-select v-model="formData.customerid" placeholder="选择领用部门（用于提交出库申请）" clearable filterable>
                <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="性别">
              <el-radio-group v-model="formData.sex">
                <el-radio :value="1">男</el-radio>
                <el-radio :value="0">女</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="排序号">
              <el-input-number v-model="formData.ordernum" :min="0" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="地址">
          <el-input v-model="formData.address" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="formData.remark" type="textarea" />
        </el-form-item>
        <el-form-item label="是否可用">
          <el-radio-group v-model="formData.available">
            <el-radio :value="1">是</el-radio>
            <el-radio :value="0">否</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="头像">
          <ImageUpload v-model="formData.imgpath" />
        </el-form-item>
      </template>
    </CrudDialog>

    <!-- 分配角色弹窗 -->
    <el-dialog v-model="roleDialogVisible" title="分配角色" width="600px">
      <el-table :data="allRoles" @selection-change="handleRoleSelectionChange" ref="roleTableRef">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="name" label="角色名" />
        <el-table-column prop="remark" label="备注" />
      </el-table>
      <template #footer>
        <el-button @click="roleDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSaveUserRole">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, watch, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import ImageUpload from '@/components/ImageUpload.vue'
import { loadAllUser, addUser, updateUser, deleteUser, resetPwd, changeChineseToPinyin, loadUsersByDeptId, initRoleByUserId, saveUserRole } from '@/api/user'
import { loadDeptManagerLeftTreeJson } from '@/api/dept'
import { loadAllCustomerForSelect } from '@/api/customer'
import { getImageUrl } from '@/api/file'
// v1.8.84 / P2-5：页面内 any 收敛为具名类型（写法沿用调拨页 transfer/index.vue）
import type { User, UserPayload } from '@/types/user'
import type { Dept } from '@/types/dept'
import type { Role } from '@/types/role'
import type { Customer } from '@/types/customer'

/**
 * 部门树节点：后端 {@code loadDeptManagerLeftTreeJson} 返回的是带 children 的树形结构，
 * {@link Dept} 只描述单行，故此处扩展出 children。
 */
interface DeptTreeNode extends Dept {
  children?: DeptTreeNode[]
}

/**
 * 角色分配弹窗的行：后端 {@code initRoleByUserId} 在 Role 字段之外
 * 额外回填 {@code LAY_CHECKED}（该用户是否已拥有此角色），用于回显勾选。
 */
interface RoleWithChecked extends Role {
  LAY_CHECKED?: boolean
}

const tableRef = ref()
const dialogRef = ref()
const roleTableRef = ref()
const isEdit = ref(false)
const deptTree = ref<DeptTreeNode[]>([])
const deptUsers = ref<User[]>([])
const customers = ref<Customer[]>([])
const allRoles = ref<RoleWithChecked[]>([])
const roleDialogVisible = ref(false)
const currentUserId = ref(0)
const selectedRoles = ref<RoleWithChecked[]>([])

const searchParams = reactive({ name: '', address: '', deptid: null as number | null })

const userRules = {
  name: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  loginname: [{ required: true, message: '请输入登录名', trigger: 'blur' }]
}

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => { searchParams.name = ''; searchParams.address = ''; searchParams.deptid = null }
const handleAdd = () => { isEdit.value = false; dialogRef.value?.open({ sex: 1, available: 1, ordernum: 1, imgpath: '' }, false) }
const handleEdit = (row: User) => { isEdit.value = true; dialogRef.value?.open(row, true) }
/**
 * v1.8.60：新建用户不再使用固定初始口令。
 * 后端未收到显式密码时会生成随机初始口令，并在响应 data 中一次性返回；
 * 这里用弹窗强制管理员确认已记录（关闭后无法再次查看）。
 */
const showTempPwd = async (title: string, tempPwd: string) => {
  await ElMessageBox.alert(
    `临时密码：${tempPwd}（仅本次显示，关闭后无法再次查看；请立即线下告知用户本人）`,
    title,
    { confirmButtonText: '我已记录', type: 'warning' }
  )
}

const handleSubmitApi = async (data: UserPayload) => {
  if (isEdit.value) return updateUser(data)
  const res = await addUser(data) as unknown as { code?: number; data?: string }
  if (res.code === 200 && res.data) await showTempPwd('用户已创建', res.data)
  return res
}

const handleDelete = async (row: User) => {
  if (!await confirm('确认删除该用户？')) return
  await deleteUser(row.id)
  tableRef.value?.reload()
}

const handleResetPwd = async (row: User) => {
  if (!await confirm(`确认重置 ${row.name} 的密码？系统将生成随机临时密码，原密码立即失效。`)) return
  const res = await resetPwd(row.id) as unknown as { code?: number; data?: string }
  if (res.code === 200) {
    if (res.data) await showTempPwd('密码已重置', res.data)
    else ElMessage.success('重置成功')
  }
}

const handleNameChange = async (formData: UserPayload) => {
  if (formData.name && !formData.loginname) {
    try {
      const res = await changeChineseToPinyin(formData.name) as unknown as { value?: string }
      if (res.value) formData.loginname = res.value
    } catch (e) {
      // v1.8.84 / P2-3：原为空 catch。拼音转换失败不阻断建用户（loginname 可手填），
      // 属有意降级；补诊断日志只为让「自动填充没生效」可定位，不改变 UI 行为。
      console.warn('姓名转拼音失败，登录名需手工填写:', e)
    }
  }
}

const handleAssignRole = async (row: User) => {
  currentUserId.value = row.id
  try {
    const res = await initRoleByUserId(row.id) as unknown as { data?: RoleWithChecked[] }
    allRoles.value = res.data || []
    // 设置已选中
    roleDialogVisible.value = true
    await nextTick()
    allRoles.value.forEach((r: RoleWithChecked) => {
      if (r.LAY_CHECKED === true) {
        roleTableRef.value?.toggleRowSelection(r, true)
      }
    })
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。加载失败时角色弹窗不会打开（全局拦截器已弹提示），
    // 此处只补诊断日志。
    console.warn('加载用户角色列表失败:', e)
  }
}

const handleRoleSelectionChange = (rows: RoleWithChecked[]) => {
  selectedRoles.value = rows
}

const handleSaveUserRole = async () => {
  const ids = selectedRoles.value.map((r: RoleWithChecked) => r.id)
  const res = await saveUserRole(currentUserId.value, ids) as unknown as { code?: number }
  if (res.code === 200) {
    ElMessage.success('分配成功')
    roleDialogVisible.value = false
  }
}

onMounted(async () => {
  try {
    const res = await loadDeptManagerLeftTreeJson() as unknown as { data?: DeptTreeNode[] }
    deptTree.value = res.data || []
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。两个 try 各自独立（部门树挂了不影响部门下拉），
    // 补日志后可直接区分是哪一路失败。
    console.warn('用户页加载部门树失败:', e)
  }
  try {
    const cRes = await loadAllCustomerForSelect() as unknown as { data?: Customer[] }
    customers.value = cRes.data || []
  } catch (e) {
    console.warn('用户页加载部门下拉失败:', e)
  }
})
</script>

