import request from '@/utils/request'

export function loadInventoryReport() {
  return request.get('/report/inventoryReport')
}
