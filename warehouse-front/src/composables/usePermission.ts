import { useAuthStore } from '@/stores/auth'

export function usePermission() {
  const authStore = useAuthStore()

  const hasPermission = (code: string): boolean => {
    if (authStore.permissions.includes('*:*')) return true
    if (authStore.permissions.includes(code)) return true
    // 支持 entity:* 实体通配符（与后端 SaTokenConfigure.hasPermission 一致）
    const idx = code.indexOf(':')
    if (idx > 0) {
      return authStore.permissions.includes(code.substring(0, idx) + ':*')
    }
    return false
  }

  return { hasPermission }
}
