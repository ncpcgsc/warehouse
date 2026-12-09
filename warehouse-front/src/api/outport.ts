import request from '@/utils/request'
import type { OutportPayload, OutportQuery } from '@/types/outport'

export function loadAllOutport(params: OutportQuery) {
  return request.get('/outport/loadAllOutport', { params })
}

export function addOutport(id: number, number: number, remark: string) {
  return request.post('/outport/addOutport', null, { params: { id, number, remark } })
}

export function cancelOutport(id: number) {
  return request.post('/outport/cancelOutport', null, { params: { id } })
}
