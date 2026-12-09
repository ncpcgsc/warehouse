import request from '@/utils/request'
import type { InportPayload, InportQuery } from '@/types/inport'

export function loadAllInport(params: InportQuery) {
  return request.get('/inport/loadAllInport', { params })
}

export function addInport(data: InportPayload) {
  return request.post('/inport/addInport', data, { headers: { 'Content-Type': 'application/json' } })
}

/**
 * v1.8.9 多商品入库：同一供应商一次性入库多种商品。
 * 后端整单事务（任一行校验失败整批回滚），返回 { code, batchno, rows }。
 */
export function addInportBatch(data: {
  providerid: number
  paytype?: string
  inporttime?: string
  remark?: string
  items: Array<{ goodsid: number; number: number; inportprice?: number }>
}) {
  return request.post('/inport/addInportBatch', data, { headers: { 'Content-Type': 'application/json' } })
}

/** v1.8.9 按 batchno 查批次明细（供应商/商品名称已回填） */
export function loadInportBatch(batchno: string) {
  return request.get('/inport/loadInportBatch', { params: { batchno } })
}

export function updateInport(data: InportPayload) {
  return request.post('/inport/updateInport', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteInport(id: number) {
  return request.post('/inport/deleteInport', null, { params: { id } })
}

export function importInport(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  // v1.8.34（审查 P2-14）：按月份导入为「清空 + 整批写入」大事务，闸门上限 5000 行时
  // 可能超过全局默认 15s；超时后前端报错但后端事务仍在执行，用户体验差。放宽到 120s。
  return request.post('/inport/importInport', formData, { timeout: 120000 })
}

export function exportInport(params: InportQuery) {
  return request.get('/inport/exportInport', { params, responseType: 'blob' })
}

export function exportInportTemplate() {
  return request.get('/inport/exportInportTemplate', { responseType: 'blob' })
}
