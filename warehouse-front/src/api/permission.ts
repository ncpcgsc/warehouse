import request from '@/utils/request'
import type { PermissionPayload, PermissionQuery } from '@/types/permission'

export function loadPermissionManagerLeftTreeJson() {
  return request.get('/permission/loadPermissionManagerLeftTreeJson')
}

export function loadAllPermission(params: PermissionQuery) {
  return request.get('/permission/loadAllPermission', { params })
}

export function addPermission(data: PermissionPayload) {
  return request.post('/permission/addPermission', data)
}

export function updatePermission(data: PermissionPayload) {
  return request.post('/permission/updatePermission', data)
}

export function deletePermission(id: number) {
  return request.post('/permission/deletePermission', null, { params: { id } })
}

export function loadPermissionMaxOrderNum() {
  return request.get('/permission/loadPermissionMaxOrderNum')
}
