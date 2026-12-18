<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">备品备件管理</h1>
      <p class="page-header-desc">维护备件编码、规格型号、单位、图片与库存预警阈值</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="备品备件名">
          <el-input v-model="searchParams.goodsname" placeholder="备品备件名" clearable />
        </el-form-item>
        <el-form-item label="产品编码">
          <el-input v-model="searchParams.productcode" placeholder="产品编码" clearable />
        </el-form-item>
        <el-form-item label="供应商">
          <el-select v-model="searchParams.providerid" placeholder="全部" clearable filterable>
            <el-option v-for="p in providers" :key="p.id" :label="p.providername" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="searchParams.categoryid" placeholder="全部" clearable filterable>
            <el-option v-for="c in categories" :key="c.id" :label="c.catename" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="附加属性">
          <el-input v-model="searchParams.attribute" placeholder="附加属性" clearable />
        </el-form-item>
      </SearchForm>

      <CrudTable ref="tableRef" :load-api="loadAllGoods" :search-params="searchParams">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column label="图片" width="80">
          <template #default="{ row }">
            <el-image v-if="row.goodsimg" :src="getImageUrl(row.goodsimg)" style="width:50px;height:50px" fit="cover" :preview-src-list="[getImageUrl(row.goodsimg)]" />
          </template>
        </el-table-column>
        <el-table-column prop="goodsname" label="备品备件名" />
        <el-table-column prop="providername" label="供应商" />
        <el-table-column prop="categoryname" label="分类" />
        <el-table-column prop="productcode" label="产品编码" />
        <el-table-column prop="size" label="规格" />
        <el-table-column prop="goodspackage" label="单位" width="60" />
        <el-table-column prop="price" label="价格" width="80" />
        <el-table-column prop="number" label="库存" width="80" />
        <el-table-column prop="dangernum" label="预警值" width="80" />
        <el-table-column label="附加属性" min-width="160">
          <template #default="{ row }">
            <template v-if="row.attribute">
              <div v-for="(item, idx) in parseAttribute(row.attribute)" :key="idx" style="line-height:1.4">{{ item.key }}:{{ item.value }}</div>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag :type="row.available === 1 ? 'success' : 'danger'" size="small">
              {{ row.available === 1 ? '上架' : '下架' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button :type="row.available === 1 ? 'warning' : 'success'" link @click="handleToggleAvailable(row)">{{ row.available === 1 ? '下架' : '上架' }}</el-button>
            <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #toolbar>
          <el-button type="success" @click="importVisible = true">
            <el-icon><Upload /></el-icon> 导入
          </el-button>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon> 添加
          </el-button>
        </template>
      </CrudTable>
    </el-card>

    <ExcelImportDialog v-model="importVisible" mode="goods" @success="tableRef?.reload()" />

    <CrudDialog ref="dialogRef" :submit-api="handleSubmitApi" :rules="rules" width="900px" label-position="top" @success="tableRef?.reload()">
      <template #default="{ formData }">
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="备品备件名" prop="goodsname">
              <el-input v-model="formData.goodsname" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="供应商" prop="providerid">
              <el-select v-model="formData.providerid" placeholder="选择供应商" filterable>
                <el-option v-for="p in providers" :key="p.id" :label="p.providername" :value="p.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="16">
            <el-form-item label="产品编码" prop="productcode">
              <el-input
                v-model="formData.productcode"
                placeholder="可留空自动生成，或手填唯一编码"
                @blur="handleCheckProductCode(formData)"
              >
                <template #append>
                  <el-button @click="fillAutoCode(formData)">自动生成</el-button>
                </template>
              </el-input>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="分类" prop="categoryid">
              <div style="display:flex;gap:4px;width:100%">
                <el-select v-model="formData.categoryid" placeholder="选择分类" filterable style="flex:1">
                  <el-option v-for="c in categories" :key="c.id" :label="c.catename" :value="c.id" />
                </el-select>
                <el-popover placement="bottom" :width="220" trigger="click" ref="categoryPopoverRef">
                  <template #reference>
                    <el-button :icon="Plus" />
                  </template>
                  <div style="display:flex;gap:8px">
                    <el-input v-model="newCategoryName" placeholder="新分类名称" size="small" clearable @keyup.enter="handleQuickAddCategory(formData)" />
                    <el-button type="primary" size="small" :disabled="!newCategoryName.trim()" @click="handleQuickAddCategory(formData)">添加</el-button>
                  </div>
                </el-popover>
              </div>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="产地编码" prop="promitcode">
              <el-input v-model="formData.promitcode" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="规格" prop="size">
              <el-input v-model="formData.size" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="单位" prop="goodspackage">
              <el-input v-model="formData.goodspackage" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="价格" prop="price">
              <el-input-number v-model="formData.price" :min="0" :precision="4" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="库存" prop="number">
              <el-input-number v-model="formData.number" :min="0" :precision="4" disabled />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="预警值" prop="dangernum">
              <el-input-number v-model="formData.dangernum" :min="0" :precision="4" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="24">
            <el-form-item label="附加属性">
              <div style="width:100%">
                <div v-for="(item, idx) in attrList" :key="idx" style="display:flex;gap:8px;margin-bottom:6px;align-items:center">
                  <el-input v-model="item.key" placeholder="属性名" style="flex:1" />
                  <el-input v-model="item.value" placeholder="属性值" style="flex:1" />
                  <el-button type="danger" :icon="Delete" link @click="attrList.splice(idx, 1); syncAttribute(formData)" />
                </div>
                <el-button type="primary" link @click="attrList.push({ key: '', value: '' })">
                  <el-icon><Plus /></el-icon> 添加属性
                </el-button>
              </div>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="24">
            <el-form-item label="描述" prop="description">
              <el-input v-model="formData.description" type="textarea" :rows="2" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="24">
            <el-form-item label="备品备件图片">
              <ImageUpload v-model="formData.goodsimg" />
            </el-form-item>
          </el-col>
        </el-row>
      </template>
    </CrudDialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload, Delete } from '@element-plus/icons-vue'
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import ExcelImportDialog from '@/components/ExcelImportDialog.vue'
import ImageUpload from '@/components/ImageUpload.vue'
import { loadAllGoods, addGoods, updateGoods, deleteGoods, updateGoodsAvailable, checkProductCode } from '@/api/goods'
import { loadAllProviderForSelect } from '@/api/provider'
import { loadAllCategoryForSelect, addCategory } from '@/api/category'
import { getImageUrl } from '@/api/file'
// v1.8.84 / P2-5：页面内宽松类型收敛为具名类型
import type { Goods, GoodsPayload } from '@/types/goods'
import type { Provider } from '@/types/provider'
import type { Category } from '@/types/category'

/** CrudDialog 表单模型：新增时为空对象，故全部字段可选（与 GoodsPayload 同形） */
type GoodsFormModel = Partial<Goods>

/**
 * ElMessageBox 取消时 reject 'cancel'（字符串）或带 message='cancel' 的对象；
 * 其余一律按真实失败提示。用于收敛 catch 子句的宽松类型。
 */
const isCancelError = (e: unknown): boolean => {
  if (e === 'cancel') return true
  const msg = (e as { message?: unknown } | null | undefined)?.message
  return msg === 'cancel'
}

/** 取异常的可读文案（保持原 `e?.message || '请重试'` 的口径） */
const errorTextOf = (e: unknown): string => {
  const msg = (e as { message?: unknown } | null | undefined)?.message
  return msg ? String(msg) : '请重试'
}

const tableRef = ref()
const dialogRef = ref()
const importVisible = ref(false)
const categoryPopoverRef = ref()
const isEdit = ref(false)
const providers = ref<Provider[]>([])
const categories = ref<Category[]>([])
const newCategoryName = ref('')
const attrList = ref<{ key: string; value: string }[]>([])

const autoProductCode = (formData?: GoodsFormModel) => {
  const name = (formData?.goodsname || '').trim()
  const spec = (formData?.size || '').trim()
  const unit = (formData?.goodspackage || '').trim()
  if (!name) return ''
  return [name, spec, unit].filter(Boolean).join('-')
}

watch(attrList, () => {
  const fd = dialogRef.value?.formData
  if (fd) syncAttribute(fd.value || fd)
}, { deep: true })

const searchParams = reactive({
  goodsname: '',
  productcode: '',
  attribute: '',
  providerid: null as number | null,
  categoryid: null as number | null
})

const rules = {
  goodsname: [{ required: true, message: '请输入备品备件名', trigger: 'blur' }],
  providerid: [{ required: true, message: '请选择供应商', trigger: 'change' }],
  categoryid: [{ required: true, message: '请选择分类', trigger: 'change' }]
}

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => {
  searchParams.goodsname = ''
  searchParams.productcode = ''
  searchParams.attribute = ''
  searchParams.providerid = null
  searchParams.categoryid = null
}
const parseAttribute = (val: string): { key: string; value: string }[] => {
  try { return JSON.parse(val) } catch { return [] }
}
const syncAttribute = (formData: GoodsFormModel) => {
  const valid = attrList.value.filter(a => a.key.trim())
  formData.attribute = valid.length ? JSON.stringify(valid) : ''
}
const handleAdd = () => {
  isEdit.value = false
  attrList.value = []
  dialogRef.value?.open({}, false)
}
const handleEdit = (row: Goods) => {
  isEdit.value = true
  attrList.value = row.attribute ? parseAttribute(row.attribute) : []
  dialogRef.value?.open(row, true)
}
const handleSubmitApi = (data: GoodsPayload) => isEdit.value ? updateGoods(data) : addGoods(data)

const fillAutoCode = (formData: GoodsFormModel) => {
  formData.productcode = autoProductCode(formData)
}

const handleCheckProductCode = async (formData: GoodsFormModel) => {
  const code = (formData.productcode || '').trim()
  if (!code) return
  try {
    const res = (await checkProductCode(code, isEdit.value ? formData.id : undefined)) as unknown as { exists?: boolean }
    if (res && res.exists) {
      ElMessage.warning('商品编码已存在：' + code + '，请更换后再保存')
    }
  } catch { /* 编码查重接口异常时静默忽略，不妨碍保存流程 */ }
}
const handleToggleAvailable = async (row: Goods) => {
  const newStatus = row.available === 1 ? 0 : 1
  const action = newStatus === 1 ? '上架' : '下架'
  try {
    await ElMessageBox.confirm(`确认${action}该备品备件？`, '提示', { type: 'warning' })
    await updateGoodsAvailable(row.id, newStatus)
    ElMessage.success(`${action}成功`)
    tableRef.value?.reload()
  } catch (e: unknown) {
    if (!isCancelError(e)) {
      ElMessage.error(`${action}失败：${errorTextOf(e)}`)
    }
  }
}
const handleQuickAddCategory = async (formData: GoodsFormModel) => {
  const name = newCategoryName.value.trim()
  if (!name) return
  const res = (await addCategory({ catename: name })) as unknown as { code?: number; msg?: string }
  if (res.code === 200) {
    ElMessage.success('分类创建成功')
    const list = (await loadAllCategoryForSelect()) as unknown as { data?: Category[] }
    categories.value = list.data || []
    const created = (list.data || []).find((c: Category) => c.catename === name)
    if (created) formData.categoryid = created.id
    newCategoryName.value = ''
    categoryPopoverRef.value?.hide()
  } else {
    ElMessage.error(res.msg || '创建失败')
  }
}
const handleDelete = async (row: Goods) => {
  try {
    await ElMessageBox.confirm('确认删除该备品备件？', '提示', { type: 'warning' })
    await deleteGoods(row.id)
    ElMessage.success('删除成功')
    tableRef.value?.reload()
  } catch (e: unknown) {
    if (!isCancelError(e)) {
      ElMessage.error('删除失败')
    }
  }
}

// v1.8.84 / P2：供应商 / 分类两个下拉互不依赖，原依次 await 串行等待，改为并行（各自失败互不影响）
onMounted(async () => {
  const [providerRes, categoryRes] = await Promise.allSettled([loadAllProviderForSelect(), loadAllCategoryForSelect()])
  if (providerRes.status === 'fulfilled') {
    providers.value = (providerRes.value as unknown as { data?: Provider[] }).data || []
  }
  if (categoryRes.status === 'fulfilled') {
    categories.value = (categoryRes.value as unknown as { data?: Category[] }).data || []
  }
})
</script>

<style scoped>
:deep(.el-col .el-form-item) {
  margin-bottom: 12px;
}
:deep(.el-input-number) {
  width: 100%;
}
</style>
