import request from '@/utils/request'

export function loadAllRequisition(params: any) {
  return request.get('/requisition/loadAllRequisition', { params })
}

export function loadRequisitionItems(requisitionid: number) {
  return request.get('/requisition/loadRequisitionItems', { params: { requisitionid } })
}

export function loadItemsBatch(ids: number[]) {
  return request.get('/requisition/loadItemsBatch', { params: { ids: ids.join(',') } })
}

export function addRequisition(data: any) {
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
