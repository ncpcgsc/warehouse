import request from '@/utils/request'
import type { PermissionPayload, PermissionQuery } from '@/types/permission'

export function loadIndexLeftMenuJson() {
  return request.get('/menu/loadIndexLeftMenuJson')
}

export function loadMenuManagerLeftTreeJson() {
  return request.get('/menu/loadMenuManagerLeftTreeJson')
}

/**
 * 菜单管理分页查询。
 *
 * <p>菜单与权限同表（sys_permission，type=menu），故复用 {@link PermissionQuery}。
 */
export function loadAllMenu(params: PermissionQuery) {
  return request.get('/menu/loadAllMenu', { params })
}

/** 新增菜单（表单提交：后端 addMenu 走 PermissionVo 非 @RequestBody 绑定） */
export function addMenu(data: PermissionPayload) {
  return request.post('/menu/addMenu', data)
}

/** 修改菜单（同上，表单提交） */
export function updateMenu(data: PermissionPayload) {
  return request.post('/menu/updateMenu', data)
}

export function deleteMenu(id: number) {
  return request.post('/menu/deleteMenu', null, { params: { id } })
}

export function loadMenuMaxOrderNum() {
  return request.get('/menu/loadMenuMaxOrderNum')
}

export function checkMenuHasChildrenNode(id: number) {
  return request.get('/menu/checkMenuHasChildrenNode', { params: { id } })
}
