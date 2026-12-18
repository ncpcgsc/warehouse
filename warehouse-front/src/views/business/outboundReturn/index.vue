<template>
  <div class="page-container">
    <div class="page-header animate-fade-in-up">
      <h1 class="page-header-title">出库退货</h1>
      <p class="page-header-desc">领用退回登记，冲回已出库数量</p>
    </div>
    <el-card>
      <SearchForm v-model="searchParams" @search="handleSearch" @reset="handleReset">
        <el-form-item label="部门">
          <el-select v-model="searchParams.customerid" placeholder="全部" clearable filterable>
            <el-option v-for="c in customers" :key="c.id" :label="c.customername" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="备品备件">
          <el-select v-model="searchParams.goodsid" placeholder="全部" clearable filterable>
            <el-option v-for="g in goodsList" :key="g.id" :label="g.goodsname" :value="g.id" />
          </el-select>
        </el-form-item>
      </SearchForm>

      <CrudTable ref="tableRef" :load-api="loadAllOutboundReturn" :search-params="searchParams">
        <el-table-column type="selection" width="50" />
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="customername" label="部门" />
        <el-table-column prop="goodsname" label="备品备件" />
        <el-table-column prop="number" label="数量" width="80" />
        <el-table-column prop="salebackprice" label="退货价" width="80" />
        <el-table-column prop="salesbacktime" label="退货时间" width="160" />
        <el-table-column prop="operateperson" label="操作员" width="100" />
        <el-table-column prop="remark" label="备注" />
        <el-table-column label="操作" width="80" fixed="right">
          <template #default="{ row }">
            <el-button type="warning" link @click="handleCancel(row)">取消</el-button>
          </template>
        </el-table-column>
      </CrudTable>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { useConfirm } from '@/composables/useConfirm'

const { confirm } = useConfirm()
import SearchForm from '@/components/SearchForm.vue'
import CrudTable from '@/components/CrudTable.vue'
import { loadAllOutboundReturn, cancelOutboundReturn } from '@/api/outboundReturn'
import { loadAllCustomerForSelect } from '@/api/customer'
import { loadAllGoodsForSelect } from '@/api/goods'

const tableRef = ref()
const customers = ref<any[]>([])
const goodsList = ref<any[]>([])
const searchParams = reactive({ customerid: null as number | null, goodsid: null as number | null })

const handleSearch = () => tableRef.value?.reload()
const handleReset = () => { searchParams.customerid = null; searchParams.goodsid = null }
const handleCancel = async (row: any) => {
  if (!await confirm('确认取消？取消将回滚备品备件库存。')) return
  const res: any = await cancelOutboundReturn(row.id)
  if (res.code === 200) {
    ElMessage.success('取消成功')
    tableRef.value?.reload()
  }
}

onMounted(async () => {
  try {
    const [cRes, gRes] = await Promise.all([loadAllCustomerForSelect(), loadAllGoodsForSelect()])
    customers.value = (cRes as any).data || []
    goodsList.value = (gRes as any).data || []
  } catch (e) {
    // v1.8.84 / P2-3：原为空 catch。仅补诊断日志，不改变 UI 行为。
    console.warn('退库页加载部门/商品下拉失败:', e)
  }
})
</script>

