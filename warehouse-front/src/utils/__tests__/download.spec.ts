import { describe, it, expect, vi, beforeEach } from 'vitest'
import { downloadBlob, downloadExcelBlob, excelDateTag } from '@/utils/download'

/**
 * v1.8.81 / 前端测试补齐（第一层·纯函数）：download 的响应校验契约。
 * 背景：responseType=blob 时未登录/异常返回的是 JSON Blob，直接下载会得到打不开的 .xlsx；
 * downloadExcelBlob 先校验。这里锁定"空响应/JSON/正常 xlsx"三类判定。
 */
describe('downloadExcelBlob', () => {
  const clickMock = vi.fn()
  beforeEach(() => {
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:mock'),
      revokeObjectURL: vi.fn(),
    })
    HTMLAnchorElement.prototype.click = clickMock
    clickMock.mockReset()
  })

  it('空 Blob（<100B）抛错', () => {
    expect(() => downloadExcelBlob(new Blob([], { type: 'application/vnd.ms-excel' }), 'x.xlsx'))
      .toThrow('响应为空')
  })

  it('JSON 类型 Blob 抛错（未登录/业务异常）', () => {
    // 需 ≥100B 才会越过"响应为空"前置校验、走到类型判断（否则先命中空响应分支）
    const blob = new Blob([JSON.stringify({ code: -1, msg: 'x'.repeat(120) })], { type: 'application/json' })
    expect(blob.size).toBeGreaterThanOrEqual(100)
    expect(() => downloadExcelBlob(blob, 'x.xlsx')).toThrow('可能未登录或查询失败')
  })

  it('正常 xlsx Blob 触发下载（a.click 被调用）', () => {
    const blob = new Blob([new Uint8Array(200)], {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    })
    downloadExcelBlob(blob, '报表.xlsx')
    expect(clickMock).toHaveBeenCalledOnce()
  })

  it('downloadBlob 用完即清理 DOM 与 URL', () => {
    const revoke = vi.fn()
    vi.stubGlobal('URL', { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: revoke })
    const bodyAppend = vi.spyOn(document.body, 'appendChild')
    const bodyRemove = vi.spyOn(document.body, 'removeChild')
    downloadBlob(new Blob([new Uint8Array(10)]), 'a.xlsx')
    expect(bodyAppend).toHaveBeenCalled()
    expect(bodyRemove).toHaveBeenCalled()
    expect(revoke).toHaveBeenCalledWith('blob:x')
    bodyAppend.mockRestore()
    bodyRemove.mockRestore()
  })
})

describe('excelDateTag', () => {
  it('导出 yyyyMMdd 格式（8 位）', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date(2026, 11, 5))
    expect(excelDateTag()).toBe('20261205')
    vi.useRealTimers()
  })
})
