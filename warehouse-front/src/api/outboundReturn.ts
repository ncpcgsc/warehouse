import request from '@/utils/request'

export function loadAllOutboundReturn(params: any) {
  return request.get('/outboundReturn/loadAllOutboundReturn', { params })
}

export function addOutboundReturn(id: number, number: number, remark: string) {
  return request.post('/outboundReturn/addOutboundReturn', null, { params: { id, number, remark } })
}

export function cancelOutboundReturn(id: number) {
  return request.post('/outboundReturn/cancelOutboundReturn', null, { params: { id } })
}