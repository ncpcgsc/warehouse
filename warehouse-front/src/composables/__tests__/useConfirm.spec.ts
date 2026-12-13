import { describe, it, expect, vi, beforeEach } from 'vitest'

/**
 * v1.8.81 / 前端测试补齐（第一层·composable）：useConfirm 的"取消即 false"契约。
 * 背景：ElMessageBox.confirm 取消时 reject，未捕获会产生 unhandled rejection；
 * 本封装把它收敛为 boolean。这里验证 resolve→true、reject→false、默认配置与透传覆盖。
 */
const confirmMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessageBox: { confirm: (...args: unknown[]) => confirmMock(...args) }
}))

import { useConfirm } from '@/composables/useConfirm'

describe('useConfirm', () => {
  beforeEach(() => {
    confirmMock.mockReset()
  })

  it('确定（resolve）返回 true', async () => {
    confirmMock.mockResolvedValueOnce('confirm')
    const { confirm } = useConfirm()
    expect(await confirm('确定删除吗？')).toBe(true)
  })

  it('取消/关闭（reject）返回 false，异常被吞掉', async () => {
    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    const { confirm } = useConfirm()
    expect(await confirm('确定删除吗？')).toBe(false)
  })

  it('默认 warning 类型 + 确定/取消文案', async () => {
    confirmMock.mockResolvedValueOnce('confirm')
    const { confirm } = useConfirm()
    await confirm('正文', '标题')
    expect(confirmMock).toHaveBeenCalledWith('正文', '标题', {
      type: 'warning',
      confirmButtonText: '确定',
      cancelButtonText: '取消',
    })
  })

  it('options 覆盖默认配置（如 danger 类型）', async () => {
    confirmMock.mockResolvedValueOnce('confirm')
    const { confirm } = useConfirm()
    await confirm('正文', undefined, { type: 'error', confirmButtonText: '删除' })
    expect(confirmMock).toHaveBeenCalledWith('正文', '提示', {
      type: 'error',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  })
})
