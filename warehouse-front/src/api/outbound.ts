import request from '@/utils/request'
import type { OutboundBatchPayload, OutboundPayload, OutboundQuery } from '@/types/outbound'

export function loadAllOutbound(params: OutboundQuery) {
  return request.get('/outbound/loadAllOutbound', { params })
}

export function addOutbound(data: OutboundPayload) {
  return request.post('/outbound/addOutbound', data, { headers: { 'Content-Type': 'application/json' } })
}

/** v1.8.10 批量出库：同一领用部门一次性出库多种商品（独立契约，对应后端 OutboundBatchVo） */
export function addOutboundBatch(data: OutboundBatchPayload) {
  return request.post('/outbound/addOutboundBatch', data, { headers: { 'Content-Type': 'application/json' } })
}

/** v1.8.10 批次明细查询：按批次号回查该批全部出库行（回填部门/商品名称） */
export function loadOutboundBatch(batchno: string) {
  return request.get('/outbound/loadOutboundBatch', { params: { batchno } })
}

export function updateOutbound(data: OutboundPayload) {
  return request.post('/outbound/updateOutbound', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteOutbound(id: number) {
  return request.post('/outbound/deleteOutbound', null, { params: { id } })
}

export function importOutbound(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  // v1.8.34（审查 P2-14）：按月份导入为大事务，放宽到 120s（同 importInport）
  return request.post('/outbound/importOutbound', formData, { timeout: 120000 })
}

export function exportOutbound(params: OutboundQuery) {
  return request.get('/outbound/exportOutbound', { params, responseType: 'blob' })
}

export function exportOutboundTemplate() {
  return request.get('/outbound/exportOutboundTemplate', { responseType: 'blob' })
}