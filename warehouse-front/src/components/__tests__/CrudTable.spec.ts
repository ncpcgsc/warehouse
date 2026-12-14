// v1.8.83-fix / R2-1：组件冒烟测试（第一批）
// 目标：给前端「零组件测试」基线打第一个桩，锁住 CrudTable 的分页/加载契约，
// 不改动任何组件源码；Element Plus 用最小桩隔离，避免引入真实 UI 依赖。
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { defineComponent, h } from 'vue'

const error = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: { error: (...args: unknown[]) => error(...args) }
}))

import CrudTable from '../CrudTable.vue'

type Grid = { code: number; count: number; data: unknown[] }
type LoadApi = (p: Record<string, unknown>) => Promise<Grid>
type TableVm = {
  tableData: unknown[]
  pagination: { page: number; limit: number; total: number }
  reload: () => void
}
const vm = (w: VueWrapper): TableVm => w.vm as unknown as TableVm

// el-table / el-pagination 只需能承载插槽；v-loading 指令注册为空实现
const stubTable = defineComponent({ name: 'ElTable', setup(_, { slots }) { return () => h('div', { class: 'stub-table' }, slots.default?.()) } })
const stubPagination = defineComponent({ name: 'ElPagination', setup(_, { slots }) { return () => h('div', { class: 'stub-pagination' }, slots.default?.()) } })

function make(loadApi: LoadApi, extra: { defaultPageSize?: number; searchParams?: Record<string, unknown> } = {}): VueWrapper {
  return mount(CrudTable, {
    props: { loadApi, ...extra },
    global: {
      stubs: { 'el-table': stubTable, 'el-pagination': stubPagination },
      directives: { loading: {} }
    }
  })
}

describe('CrudTable 冒烟', () => {
  beforeEach(() => { error.mockClear() })

  it('挂载时立即按 page=1/limit=10 加载，并写入 data/count', async () => {
    const loadApi = vi.fn(async (): Promise<Grid> => ({ code: 0, count: 37, data: [{ id: 1 }] }))
    const w = make(loadApi)
    await flushPromises()
    expect(loadApi).toHaveBeenCalledWith({ page: 1, limit: 10 })
    expect(vm(w).tableData).toEqual([{ id: 1 }])
    expect(vm(w).pagination.total).toBe(37)
  })

  it('默认每页条数按 MAX_LIMIT=500 夹紧，非法值回落 10', async () => {
    const fn = vi.fn(async (): Promise<Grid> => ({ code: 0, count: 0, data: [] }))
    make(fn, { defaultPageSize: 9999 })
    await flushPromises()
    expect(fn).toHaveBeenCalledWith({ page: 1, limit: 500 })
    const w2 = make(fn, { defaultPageSize: 0 })
    await flushPromises()
    expect(vm(w2).pagination.limit).toBe(10)
  })

  it('searchParams 展开进请求参数，reload 回到第 1 页', async () => {
    const fn = vi.fn(async (): Promise<Grid> => ({ code: 0, count: 0, data: [] }))
    const w = make(fn, { searchParams: { keyword: 'ABC' } })
    await flushPromises()
    expect(fn).toHaveBeenLastCalledWith({ page: 1, limit: 10, keyword: 'ABC' })
    vm(w).pagination.page = 4
    vm(w).reload()
    await flushPromises()
    expect(vm(w).pagination.page).toBe(1)
    expect(fn).toHaveBeenLastCalledWith({ page: 1, limit: 10, keyword: 'ABC' })
  })

  it('loadApi 抛错时清空数据并给出提示，不留脏列表', async () => {
    const fn = vi.fn(async (): Promise<Grid> => { throw new Error('network') })
    const w = make(fn)
    await flushPromises()
    expect(error).toHaveBeenCalledWith('数据加载失败，请重试')
    expect(vm(w).tableData).toEqual([])
    expect(vm(w).pagination.total).toBe(0)
  })

  it('selection-change 事件透传选中的行', async () => {
    const w = make(async (): Promise<Grid> => ({ code: 0, count: 0, data: [] }))
    await flushPromises()
    // 通过暴露的桩组件触发模板上的 @selection-change
    const stub = w.findComponent(stubTable)
    stub.vm.$emit('selection-change', [{ id: 9 }])
    expect(w.emitted('selection-change')?.[0]?.[0]).toEqual([{ id: 9 }])
  })
})
