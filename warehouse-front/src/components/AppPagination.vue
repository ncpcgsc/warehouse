<template>
  <el-pagination
    class="pager"
    v-model:current-page="pageModel"
    v-model:page-size="limitModel"
    :total="total"
    :page-sizes="[10, 20, 50]"
    layout="total, sizes, prev, pager, next"
    @current-change="emit('change')"
    @size-change="emit('change')"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
/**
 * v1.8.84 / P3：领用申请 / 待办 / 盘点 / 调拨四页的分页条（原四页各写一份完全相同的
 * el-pagination + .pager 样式）。页码或每页条数变化时触发 change，父组件据此重新加载。
 */
const props = defineProps<{
  page: number
  limit: number
  total: number
}>()

const emit = defineEmits<{
  (e: 'update:page', value: number): void
  (e: 'update:limit', value: number): void
  (e: 'change'): void
}>()

const pageModel = computed({
  get: () => props.page,
  set: (val: number) => emit('update:page', val)
})
const limitModel = computed({
  get: () => props.limit,
  set: (val: number) => emit('update:limit', val)
})
</script>

<style scoped>
.pager { margin-top: 12px; justify-content: flex-end; }
</style>
