import request from '@/utils/request'
import type { ProviderPayload, ProviderQuery } from '@/types/provider'

export function loadAllProvider(params: ProviderQuery) {
  return request.get('/provider/loadAllProvider', { params })
}

export function addProvider(data: ProviderPayload) {
  return request.post('/provider/addProvider', data, { headers: { 'Content-Type': 'application/json' } })
}

export function updateProvider(data: ProviderPayload) {
  return request.post('/provider/updateProvider', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteProvider(id: number) {
  return request.post('/provider/deleteProvider', null, { params: { id } })
}

export function loadAllProviderForSelect() {
  return request.get('/provider/loadAllProviderForSelect')
}

export function importProvider(data: { rows: string[][] }) {
  return request.post('/provider/importProvider', data, { headers: { 'Content-Type': 'application/json' } })
}

export function exportProviderTemplate() {
  return request.get('/provider/exportProviderTemplate', { responseType: 'blob' })
}
