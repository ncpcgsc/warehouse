import { describe, it, expect, vi } from 'vitest'
import { ref } from 'vue'

/**
 * v1.8.81 / 前端测试补齐（第二层·composable）：useSnapshotRestore 的快照聚合与风险判定。
 * 这是数据恢复页的核心逻辑，此前零测试。这里 mock 掉 router/api/element-plus，
 * 只验证可独立给出的纯计算语义：日期聚合、倒序、kind 优先级排序、风险/可整理计数。
 */
const routeQuery = ref<Record<string, string>>({})
const routerPush = vi.fn()
vi.mock('vue-router', () => ({
  useRoute: () => ({ query: routeQuery }),
  useRouter: () => ({ push: (...a: unknown[]) => routerPush(...a) }),
}))
vi.mock('element-plus', () => ({
  ElMessage: { warning: vi.fn(), success: vi.fn(), error: vi.fn() },
  ElMessageBox: { confirm: vi.fn(), alert: vi.fn() },
}))
vi.mock('@/api/backup', () => ({
  listSnapshots: vi.fn(),
  createRestorePlan: vi.fn(),
  executeRestore: vi.fn(),
  deleteSnapshots: vi.fn(),
}))
vi.mock('@/composables/useECharts', () => ({ CHART_COLORS: ['#409eff', '#67c23a'] }))

import { useSnapshotRestore } from '@/composables/useSnapshotRestore'

const row = (o: {
  name: string; time: string; sizeMB?: number; kind?: string; risk?: string; deletable?: boolean
}) => ({
  name: o.name,
  size: (o.sizeMB ?? 1) * 1024 * 1024,
  sizeMB: o.sizeMB ?? 1,
  lastModified: o.time,
  kind: o.kind ?? 'restore',
  kindNote: '',
  precheckNote: '',
  rows: null,
  risk: o.risk ?? 'normal',
  riskNote: '',
  deletable: o.deletable,
})

const make = () => useSnapshotRestore({
  ensurePasswordVerified: async () => true,
  planExpireSeconds: ref(300),
  loadDbConfig: async () => {},
})

describe('useSnapshotRestore 聚合', () => {
  it('按日期聚合：count/sizeMB/最新时间/kinds', () => {
    const c = make()
    c.snapshotRows.value = [
      row({ name: 'a', time: '2026-12-13 10:00:00', sizeMB: 1.5, kind: 'purge' }),
      row({ name: 'b', time: '2026-12-13 09:00:00', sizeMB: 2.25, kind: 'test' }),
      row({ name: 'c', time: '2026-12-12 08:00:00', sizeMB: 3, kind: 'import' }),
    ]
    const dates = c.snapshotDates.value
    expect(dates).toHaveLength(2)
    const d13 = dates.find((d) => d.date === '2026-12-13')!
    expect(d13.count).toBe(2)
    expect(d13.sizeMB).toBe(3.75)
    expect(d13.latest).toBe('2026-12-13 10:00:00')
    expect(d13.kinds).toEqual(['purge', 'test'])
  })

  it('日期倒序：最新日期在前', () => {
    const c = make()
    c.snapshotRows.value = [
      row({ name: 'old', time: '2026-12-11 10:00:00' }),
      row({ name: 'new', time: '2026-12-13 10:00:00' }),
    ]
    expect(c.snapshotDates.value.map((d) => d.date)).toEqual(['2026-12-13', '2026-12-11'])
  })

  it('kinds 按业务优先级排序（purge 在 test 前，与实现顺序无关）', () => {
    const c = make()
    c.snapshotRows.value = [
      row({ name: 't', time: '2026-12-13 10:00:00', kind: 'test' }),
      row({ name: 'r', time: '2026-12-13 09:00:00', kind: 'restore' }),
      row({ name: 'p', time: '2026-12-13 08:00:00', kind: 'purge' }),
    ]
    expect(c.snapshotDates.value[0].kinds).toEqual(['purge', 'restore', 'test'])
  })

  it('风险与可整理计数：high 风险计入 highRisk，deletable=false 不计 tidyable', () => {
    const c = make()
    c.snapshotRows.value = [
      row({ name: 'h1', time: '2026-12-13 10:00:00', risk: 'high' }),
      row({ name: 'h2', time: '2026-12-13 09:00:00', risk: 'high', deletable: false }),
      row({ name: 't', time: '2026-12-13 08:00:00', kind: 'test' }),
    ]
    const d = c.snapshotDates.value[0]
    expect(d.highRisk).toBe(2)
    // 可整理 = (test 或 high) 且 deletable!==false：h1(high) + t(test) 计入，h2 因 deletable=false 排除
    expect(d.tidyable).toBe(2)
  })

  it('isRowSelectable：deletable=false 不可选，其余可选', () => {
    const c = make()
    expect(c.isRowSelectable(row({ name: 'a', time: 'x', deletable: false }))).toBe(false)
    expect(c.isRowSelectable(row({ name: 'b', time: 'x' }))).toBe(true)
  })

  it('空时间行被跳过，不产生日期分组', () => {
    const c = make()
    c.snapshotRows.value = [row({ name: 'a', time: '' })]
    expect(c.snapshotDates.value).toHaveLength(0)
  })
})
