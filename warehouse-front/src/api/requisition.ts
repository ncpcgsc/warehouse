import request from '@/utils/request'
import type { RequisitionPayload, RequisitionQuery } from '@/types/requisition'

export function loadAllRequisition(params: RequisitionQuery) {
  return request.get('/requisition/loadAllRequisition', { params })
}

export function loadRequisitionItems(requisitionid: number) {
  return request.get('/requisition/loadRequisitionItems', { params: { requisitionid } })
}

export function loadItemsBatch(ids: number[]) {
  return request.get('/requisition/loadItemsBatch', { params: { ids: ids.join(',') } })
}

export function addRequisition(data: RequisitionPayload) {
  return request.post('/requisition/addRequisition', data, { headers: { 'Content-Type': 'application/json' } })
}

export function confirmRequisition(id: number) {
  return request.post('/requisition/confirmRequisition', null, { params: { id } })
}

export function rejectRequisition(id: number, reason: string) {
  return request.post('/requisition/rejectRequisition', null, { params: { id, reason } })
}

export function deleteRequisition(id: number) {
  return request.post('/requisition/deleteRequisition', null, { params: { id } })
}
