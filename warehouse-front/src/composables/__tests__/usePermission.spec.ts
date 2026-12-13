import { describe, it, expect, vi } from 'vitest'

/**
 * v1.8.81 / 前端测试补齐（第一层·composable）：usePermission 的 hasPermission 口径。
 * ★契约红线：必须与后端 SaTokenConfigure.hasPermission 完全一致——
 *   `*:*` 超管短路 → 精确命中 → entity:* 实体通配。三者任一漂移即越权或功能不可用。
 * 期望值独立给出，注释标注对应后端分支。
 */
const store = { permissions: [] as string[] }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => store
}))

import { usePermission } from '@/composables/usePermission'

describe('usePermission.hasPermission', () => {
  const setPerms = (perms: string[]) => { store.permissions = perms }

  it('*:* 超管短路：任意 code 均通过', () => {
    setPerms(['*:*'])
    const { hasPermission } = usePermission()
    expect(hasPermission('goods:save')).toBe(true)
    expect(hasPermission('backup:view')).toBe(true)
  })

  it('精确命中：持有 code 即通过', () => {
    setPerms(['goods:view', 'goods:save'])
    const { hasPermission } = usePermission()
    expect(hasPermission('goods:save')).toBe(true)
    expect(hasPermission('goods:delete')).toBe(false)
  })

  it('实体通配：goods:* 可通过 goods:任意', () => {
    setPerms(['goods:*'])
    const { hasPermission } = usePermission()
    expect(hasPermission('goods:save')).toBe(true)
    expect(hasPermission('customer:save')).toBe(false)
  })

  it('无冒号的 code 不触发通配（边界）', () => {
    setPerms(['dashboard'])
    const { hasPermission } = usePermission()
    expect(hasPermission('dashboard')).toBe(true)
    expect(hasPermission('dashboardx')).toBe(false)
  })

  it('空权限列表：全部拒绝', () => {
    setPerms([])
    const { hasPermission } = usePermission()
    expect(hasPermission('goods:view')).toBe(false)
  })
})
