import { ref } from 'vue'
import { fetchPurgeConfig } from '@/api/purge'

/** v1.8.24：数据库连接配置（只读，密码脱敏） */
export interface DbConfig {
  host?: string
  port?: string
  database?: string
  username?: string
  password?: string
  poolType?: string
  driver?: string
  initialSize?: number
  minIdle?: number
  maxActive?: number
  url?: string
}

/** v1.8.41：五类清除目标 */
export interface PurgeTarget {
  key: string
  name: string
  rows: number
  linked: boolean
  tables: string[]
}

/**
 * v1.8.42：清空数据所需的连接配置 + 五类目标行数（原 system/data-recovery/index.vue 页面级共享）。
 *
 * 抽出为共享 composable，使「数据库连接配置」卡片与「清空数据」卡片看到同一套数据，
 * 快照恢复完成后刷新配置时也能同步更新两侧。
 */
export function usePurgeConfig() {
  const dbConfig = ref<DbConfig | null>(null)
  const purgeTargets = ref<PurgeTarget[]>([])
  const configLoading = ref(false)

  /** 读取连接配置 + 五类清除目标行数 */
  const loadDbConfig = async () => {
    configLoading.value = true
    try {
      const res: any = await fetchPurgeConfig()
      if (res?.code === 200 && res.data) {
        dbConfig.value = res.data.db || null
        purgeTargets.value = Array.isArray(res.data.targets) ? res.data.targets : []
      }
    } catch {
      // 拦截器已提示错误
    } finally {
      configLoading.value = false
    }
  }

  return {
    dbConfig,
    purgeTargets,
    configLoading,
    loadDbConfig
  }
}
