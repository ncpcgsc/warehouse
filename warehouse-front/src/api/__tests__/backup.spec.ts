import { describe, it, expect, vi, beforeEach } from 'vitest'

/**
 * v1.8.79 / P0：恢复类接口的凭据必须走 POST 表单体，不得进入 URL query。
 *
 * <p>为什么这里是硬闸门：后端异常日志会记录 query string，密码/一次性确认码一旦放 query
 * 就会随异常落盘。修复前三个函数都用 `{ params: {...} }`，本测试用**独立期望值**
 * 断言调用形状，旧实现必然 FAIL。
 */

// vi.mock 会被提升到文件顶部，mock 函数必须用 vi.hoisted 预置，否则 TDZ 报错
const { postMock, getMock } = vi.hoisted(() => ({
  postMock: vi.fn(() => Promise.resolve({ code: 200 })),
  getMock: vi.fn(() => Promise.resolve({ code: 0, data: [] }))
}))

vi.mock('@/utils/request', () => ({
  default: {
    post: postMock,
    get: getMock
  }
}))

import { createRestorePlan, executeRestore, restoreBackup } from '@/api/backup'

beforeEach(() => {
  postMock.mockClear()
  getMock.mockClear()
})

describe('恢复接口凭据传输（P0 闸门）', () => {
  it('★ createRestorePlan：密码在 body，不在 params', async () => {
    await createRestorePlan('MyP@ssw0rd', 'pre-import_20261210.sql')

    expect(postMock).toHaveBeenCalledTimes(1)
    const [url, body, config] = postMock.mock.calls[0] as any[]
    expect(url).toBe('/sys/backup/restore-plan')
    expect(body).toEqual({ password: 'MyP@ssw0rd', file: 'pre-import_20261210.sql' })
    expect(config).toBeUndefined()
    expect(JSON.stringify(postMock.mock.calls[0])).not.toContain('params')
  })

  it('★ executeRestore：一次性确认码在 body，不在 params', async () => {
    await executeRestore('123456', 'pre-import_20261210.sql', true)

    const [url, body, config] = postMock.mock.calls[0] as any[]
    expect(url).toBe('/sys/backup/restore-execute')
    expect(body).toEqual({ code: '123456', file: 'pre-import_20261210.sql', ackRisk: true })
    expect(config).toBeUndefined()
    expect(JSON.stringify(postMock.mock.calls[0])).not.toContain('params')
  })

  it('★ restoreBackup：历史入口同样不放 query（防止后续误传凭据）', async () => {
    await restoreBackup('MyP@ssw0rd', 'pre-import_20261210.sql', false)

    const [url, body, config] = postMock.mock.calls[0] as any[]
    expect(url).toBe('/sys/backup/restore')
    // v1.8.84 / P2-1：历史入口补登录密码二次校验，body 必须带 password
    expect(body).toEqual({ password: 'MyP@ssw0rd', file: 'pre-import_20261210.sql', ackRisk: false })
    expect(config).toBeUndefined()
  })

  it('★ 反向断言：任何恢复调用都不产生第二个带 query 的请求', async () => {
    await createRestorePlan('secret', 'a.sql')
    await executeRestore('654321', 'a.sql', false)

    expect(postMock).toHaveBeenCalledTimes(2)
    expect(getMock).not.toHaveBeenCalled()
    for (const call of postMock.mock.calls) {
      const [url, body, config] = call as any[]
      expect(url.startsWith('/sys/backup/restore')).toBe(true)
      expect(config).toBeUndefined()
      expect(String(body.file)).toMatch(/^[A-Za-z0-9_.-]+\.sql$/)
    }
  })
})
