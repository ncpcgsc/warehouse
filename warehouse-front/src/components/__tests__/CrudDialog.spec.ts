// v1.8.83-fix / R2-1：组件冒烟测试（第一批）
// 锁住 CrudDialog 的「深拷贝编辑数据 / 成功回调 / 失败提示」契约。
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { defineComponent, h } from 'vue'

const success = vi.fn()
const err = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: {
    success: (...a: unknown[]) => success(...a),
    error: (...a: unknown[]) => err(...a)
  }
}))

import CrudDialog from '../CrudDialog.vue'

type SubmitApi = (d: Record<string, unknown>) => Promise<unknown>
type DialogVm = {
  visible: boolean
  isEdit: boolean
  submitting: boolean
  formData: Record<string, unknown>
  open: (data?: Record<string, unknown>, edit?: boolean) => void
  handleSubmit: () => Promise<void>
}
const vm = (w: VueWrapper): DialogVm => w.vm as unknown as DialogVm

const stubDialog = defineComponent({
  name: 'ElDialog',
  setup(_, { slots }) {
    return () => h('div', { class: 'stub-dialog' }, [
      slots.header?.(), slots.default?.(), slots.footer?.()
    ])
  }
})
// el-form 必须暴露 validate(cb)，否则 handleSubmit 会在 `if (!formRef.value) return` 后
// 因缺方法而失败——这里用最小真实行为桩，不用 mock 掉组件本身。
const stubForm = defineComponent({
  name: 'ElForm',
  methods: {
    validate(cb: (ok: boolean) => void | Promise<void>) { return cb(true) },
    resetFields() { /* noop */ }
  },
  setup(_, { slots }) { return () => h('div', { class: 'stub-form' }, slots.default?.()) }
})
const stub = (name: string) => defineComponent({
  name, setup(_, { slots }) { return () => h('div', { class: 'stub-' + name }, slots.default?.()) }
})

function make(submitApi: SubmitApi): VueWrapper {
  return mount(CrudDialog, {
    props: { submitApi },
    global: {
      stubs: {
        'el-dialog': stubDialog, 'el-form': stubForm,
        'el-button': stub('ElButton'), 'el-icon': stub('ElIcon'),
        'Edit': true, 'Plus': true, 'Close': true, 'Check': true
      }
    }
  })
}

describe('CrudDialog 冒烟', () => {
  beforeEach(() => { success.mockClear(); err.mockClear() })

  it('初始不显示，open() 后可见且暴露表单数据', async () => {
    const w = make(async (): Promise<{ code: number; msg: string }> => ({ code: 200, msg: 'ok' }))
    await flushPromises()
    vm(w).open({ name: 'A' }, true)
    await flushPromises()
    expect(vm(w).visible).toBe(true)
    expect(vm(w).isEdit).toBe(true)
    expect(vm(w).formData).toEqual({ name: 'A' })
  })

  it('编辑数据是深拷贝，不会污染调用方原对象', async () => {
    const w = make(async () => ({ code: 200, msg: 'ok' }))
    const src = { nested: { v: 1 } }
    vm(w).open(src, true)
    ;(vm(w).formData.nested as { v: number }).v = 99
    expect(src.nested.v).toBe(1)
  })

  it('提交成功：调用 submitApi、提示成功并 emit success', async () => {
    const api = vi.fn(async () => ({ code: 200, msg: '保存成功' }))
    const w = make(api)
    vm(w).open({ name: 'B' })
    await flushPromises()
    await vm(w).handleSubmit()
    await flushPromises()
    expect(api).toHaveBeenCalledWith({ name: 'B' })
    expect(success).toHaveBeenCalledWith('保存成功')
    expect(w.emitted('success')).toBeTruthy()
    expect(vm(w).visible).toBe(false)
  })

  it('提交失败（code != 200）：提示错误且不 emit success、不关闭', async () => {
    const w = make(async () => ({ code: -1, msg: '编号重复' }))
    vm(w).open({ name: 'C' })
    await flushPromises()
    await vm(w).handleSubmit()
    await flushPromises()
    expect(err).toHaveBeenCalledWith('编号重复')
    expect(w.emitted('success')).toBeFalsy()
    expect(vm(w).visible).toBe(true)
  })

  it('提交抛异常：网络错误提示，submitting 复位', async () => {
    const spy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const w = make(async () => { throw new Error('offline') })
    vm(w).open({ name: 'D' })
    await flushPromises()
    await vm(w).handleSubmit()
    await flushPromises()
    expect(err).toHaveBeenCalledWith('offline')
    expect(vm(w).submitting).toBe(false)
    spy.mockRestore()
  })
})
