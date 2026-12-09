import request from '@/utils/request'
import type { OutboundReturnPayload, OutboundReturnQuery } from '@/types/outboundReturn'

export function loadAllOutboundReturn(params: OutboundReturnQuery) {
  return request.get('/outboundReturn/loadAllOutboundReturn', { params })
}

export function addOutboundReturn(id: number, number: number, remark: string) {
  return request.post('/outboundReturn/addOutboundReturn', null, { params: { id, number, remark } })
}

export function cancelOutboundReturn(id: number) {
  return request.post('/outboundReturn/cancelOutboundReturn', null, { params: { id } })
}