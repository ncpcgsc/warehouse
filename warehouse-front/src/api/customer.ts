import request from '@/utils/request'
import type { CustomerPayload, CustomerQuery } from '@/types/customer'

export function loadAllCustomer(params: CustomerQuery) {
  return request.get('/customer/loadAllCustomer', { params })
}

export function addCustomer(data: CustomerPayload) {
  return request.post('/customer/addCustomer', data, { headers: { 'Content-Type': 'application/json' } })
}

export function updateCustomer(data: CustomerPayload) {
  return request.post('/customer/updateCustomer', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteCustomer(id: number) {
  return request.delete('/customer/deleteCustomer', { params: { id } })
}

export function loadAllCustomerForSelect() {
  return request.get('/customer/loadAllCustomerForSelect')
}
