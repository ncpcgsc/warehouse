import request from '@/utils/request'
import type { DeptPayload, DeptQuery } from '@/types/dept'

export function loadDeptManagerLeftTreeJson() {
  return request.get('/dept/loadDeptManagerLeftTreeJson')
}

export function loadAllDept(params: DeptQuery) {
  return request.get('/dept/loadAllDept', { params })
}

export function addDept(data: DeptPayload) {
  return request.post('/dept/addDept', data)
}

export function updateDept(data: DeptPayload) {
  return request.post('/dept/updateDept', data)
}

export function deleteDept(id: number) {
  return request.post('/dept/deleteDept', null, { params: { id } })
}

export function loadDeptMaxOrderNum() {
  return request.get('/dept/loadDeptMaxOrderNum')
}

export function checkDeptHasChildrenNode(id: number) {
  return request.get('/dept/checkDeptHasChildrenNode', { params: { id } })
}
