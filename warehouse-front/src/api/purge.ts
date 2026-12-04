import request from '@/utils/request'

/**
 * 「清空数据」（对应后端 /sys/purge，仅超级管理员可用）。
 *
 * 与 Excel 备份/导入（api/excel.ts）同级别：全量数据操作 + 清空前 SQL 快照，
 * 耗时可能超过默认 15s 超时，故同样放宽 timeout。
 */
const TIMEOUT = 300000

/** 数据库连接配置（只读，密码脱敏）+ 待清空表清单与当前行数 */
export function fetchPurgeConfig() {
  return request.get('/sys/purge/config', { timeout: TIMEOUT })
}

/**
 * 生成清空计划：输入登录密码 → 返回 6 位一次性确认码 + 表清单 + 当前行数。
 * 确认码有效期 10 分钟、一次性消费。
 */
export function createPurgePlan(password: string) {
  return request.post('/sys/purge/plan', { password }, { timeout: TIMEOUT })
}

/**
 * 执行选择性清空（v1.8.41）。
 * @param code 页面展示的 6 位一次性确认码（回填）
 * @param targets 勾选的清除目标 key 数组（inport/sales/goods/provider/customer）
 * 强制先做全库快照，快照失败即中止。
 */
export function executePurge(code: string, targets: string[]) {
  return request.post(
    '/sys/purge/execute',
    { code, targets: (targets || []).join(',') },
    { timeout: TIMEOUT }
  )
}
