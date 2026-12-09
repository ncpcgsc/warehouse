import request from '@/utils/request'
import type { InventorySnapshotQuery } from '@/types/inventorySnapshot'

export function loadAllInventorySnapshot(params: InventorySnapshotQuery) {
  return request.get('/inventorySnapshot/loadAll', { params })
}

export function loadAllSnapshotDates() {
  return request.get('/inventorySnapshot/loadAllDates')
}

/**
 * v1.8.21 月末库存快照管理页 · 月度摘要列表（每行 = 一个快照日期）。
 * @param month 月份筛选（yyyy-MM，空 = 全部）
 */
export function loadMonthSummaries(month: string) {
  return request.get('/inventorySnapshot/loadMonths', { params: { month } })
}

/**
 * v1.8.21 按快照日期删除整期快照（高危：历史月末留档不可重算）。
 */
export function deleteSnapshot(snapshotDate: string) {
  return request.post('/inventorySnapshot/deleteSnapshot', null, { params: { snapshotDate } })
}

export function generateSnapshot(snapshotDate: string) {
  return request.post('/inventorySnapshot/generateSnapshot', null, { params: { snapshotDate } })
}

export function exportSnapshot(snapshotDate: string) {
  return request.get('/inventorySnapshot/exportSnapshot', { params: { snapshotDate }, responseType: 'blob' })
}
