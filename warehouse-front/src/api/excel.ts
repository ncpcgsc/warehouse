import request from '@/utils/request'

/**
 * Excel 数据备份 / 导入（对应后端 /sys/excel，仅超级管理员可用）。
 * 这三个操作涉及全量数据读写 + 导入前 SQL 快照，耗时可能超过默认 15s 超时，
 * 故单独放宽 timeout（与「数据恢复」页的恢复操作同级别等待）。
 */
const TIMEOUT = 300000

/**
 * 高危操作前的「再次输入登录密码」二次验证（仅超级管理员）。
 * 验证通过后前端在页面内存中标记 verified，刷新页面需重新验证。
 */
export function verifyExcelPassword(password: string) {
  return request.post('/sys/excel/verify', { password }, { timeout: TIMEOUT })
}

/** 导出全部业务数据为 Excel；force=true 覆盖当日已存在的备份 */
export function exportExcel(force: boolean) {
  return request.post('/sys/excel/export', null, { params: { force }, timeout: TIMEOUT })
}

/** 生成导入计划：校验登录密码后返回一次性确认码 */
export function planImport(password: string) {
  return request.post('/sys/excel/import-plan', { password }, { timeout: TIMEOUT })
}

/** 从固定路径读取 Excel 并覆盖写入系统（需服务端一次性确认码） */
export function importExcel(code: string) {
  return request.post('/sys/excel/import', null, { params: { code }, timeout: TIMEOUT })
}
