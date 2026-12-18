import request from '@/utils/request'

/** 列出所有备份文件 */
export function listBackups() {
  return request.get('/sys/backup/list')
}

/**
 * v1.8.26：快照列表（含内容预检与当前库行数对比）。
 * 返回 data.rows（快照行，含 rows/risk/kind 等字段）与 data.current（当前库关键表行数）。
 */
export function listSnapshots() {
  return request.get('/sys/backup/snapshots')
}

/**
 * v1.8.28：整理快照 —— 永久删除选中的 .sql 快照文件（不进回收站，不可恢复）。
 *
 * 服务端守卫（前端无法绕过）：删除后备份目录必须至少保留一份快照，
 * 且至少保留一份完整备份（来源为 清空前 / 导入前 / 恢复前）。
 *
 * @param files 待删除的快照文件名；文件名白名单 `[A-Za-z0-9_\-.]+\.sql` 不含逗号，故用逗号拼接
 */
export function deleteSnapshots(files: string[]) {
  return request.post('/sys/backup/snapshot-delete', null, { params: { files: files.join(',') } })
}

/**
 * v1.8.26：生成恢复计划（第 1 道闸门）。
 * 校验登录密码成功后才返回一次性确认码 confirmCode。
 *
 * v1.8.79 / P0：password 改走 POST 表单体，不再出现在 URL query。
 * 原因：异常日志会原文记录 query string，密码一旦放 query 就会落盘；
 * 后端 @PostMapping 的同名 String 形参可直接绑定 form-urlencoded 请求体，签名不变。
 */
export function createRestorePlan(password: string, file: string) {
  return request.post('/sys/backup/restore-plan', { password, file })
}

/**
 * v1.8.26：执行恢复（第 2、3 道闸门）。
 * @param ackRisk 目标快照被判定「数据大幅缩水」时必须显式传 true，否则后端直接拦截
 *
 * v1.8.79 / P0：code 是一次性确认码（凭据），同样改走 POST 表单体。
 */
export function executeRestore(code: string, file: string, ackRisk: boolean) {
  return request.post('/sys/backup/restore-execute', { code, file, ackRisk })
}

/**
 * 从指定备份文件恢复数据库（历史接口：无一次性确认码）。
 * 页面自 v1.8.26 起统一走 createRestorePlan + executeRestore，此处仅供兼容保留。
 *
 * v1.8.79 / P0：恢复类入口统一走表单体，避免后续有人在此处误传凭据到 query。
 *
 * v1.8.84 / P2-1：补 password 形参。修复前后端该入口只校验登录态 + 超管，
 * 是全项目唯一「仅凭会话即可覆盖全库」的路径；现与 restore-plan 同口径要求
 * 本人登录密码，签名同步变更（无页面调用本函数，仅兼容脚本）。
 */
export function restoreBackup(password: string, file: string, ackRisk = false) {
  return request.post('/sys/backup/restore', { password, file, ackRisk })
}
