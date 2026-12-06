import request from '@/utils/request'

/**
 * 账本重建只读预检（对应后端 /sys/ledger/precheck，仅超级管理员可用）。
 *
 * v1.8.66 / H-02 阶段 1：**只读**，不写任何业务表、不触发覆盖导入、不消费确认码。
 * 用途是在执行破坏性导入之前，先看清「按完整事件口径重建会得到什么、会卡在哪里」。
 *
 * 预检需要投影全部有效凭证并回放，耗时可能超过默认 15s 超时，故单独放宽。
 */
const TIMEOUT = 300000

/** 执行账本重建只读预检，返回事件计数、预计终态、差异明细、阻断项与提示项 */
export function precheckLedger() {
  return request.get('/sys/ledger/precheck', { timeout: TIMEOUT })
}
