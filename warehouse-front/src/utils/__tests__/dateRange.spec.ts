import { describe, it, expect, vi, afterEach } from 'vitest'
import { getDateRange } from '@/utils/dateRange'

/**
 * v1.8.81 / 前端测试补齐（第一层·纯函数）：dateRange 的日期区间语义。
 * 期望值由测试独立给出（用固定"当前时间"注入），不从实现反推。
 */
describe('getDateRange', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  const freeze = (y: number, m: number, d: number) => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date(y, m - 1, d, 10, 0, 0))
  }

  it('today：起止均为当天', () => {
    freeze(2026, 12, 13)
    expect(getDateRange('today')).toEqual({ startDate: '2026-12-13', endDate: '2026-12-13' })
  })

  it('yesterday：起止均为前一天（跨月边界）', () => {
    freeze(2026, 12, 1)
    expect(getDateRange('yesterday')).toEqual({ startDate: '2026-11-30', endDate: '2026-11-30' })
  })

  it('week：从周一到当天（周日归到本周一）', () => {
    freeze(2026, 12, 13) // 2026-12-13 是周日
    expect(getDateRange('week')).toEqual({ startDate: '2026-12-07', endDate: '2026-12-13' })
  })

  it('month：从当月 1 号到当天', () => {
    freeze(2026, 12, 13)
    expect(getDateRange('month')).toEqual({ startDate: '2026-12-01', endDate: '2026-12-13' })
  })

  it('quarter：从本季度首月 1 号到当天', () => {
    freeze(2026, 12, 13) // Q4 → 10-01
    expect(getDateRange('quarter')).toEqual({ startDate: '2026-10-01', endDate: '2026-12-13' })
  })

  it('year：从当年 1 月 1 号到当天', () => {
    freeze(2026, 12, 13)
    expect(getDateRange('year')).toEqual({ startDate: '2026-01-01', endDate: '2026-12-13' })
  })

  it('未知类型回退为 today（边界）', () => {
    freeze(2026, 12, 13)
    expect(getDateRange('unknown')).toEqual(getDateRange('today'))
  })

  it('单位数月份/日期补零（格式契约）', () => {
    freeze(2026, 1, 5)
    expect(getDateRange('today').startDate).toBe('2026-01-05')
  })
})
