import request from '@/utils/request'
import type { CategoryPayload, CategoryQuery } from '@/types/category'

export function loadAllCategory(params: CategoryQuery) {
  return request.get('/category/loadAllCategory', { params })
}

export function addCategory(data: CategoryPayload) {
  return request.post('/category/addCategory', data, { headers: { 'Content-Type': 'application/json' } })
}

export function updateCategory(data: CategoryPayload) {
  return request.post('/category/updateCategory', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteCategory(id: number) {
  return request.post('/category/deleteCategory', null, { params: { id } })
}

export function loadAllCategoryForSelect() {
  return request.get('/category/loadAllCategoryForSelect')
}
