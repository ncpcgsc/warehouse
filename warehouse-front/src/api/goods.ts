import request from '@/utils/request'
import type { GoodsPayload, GoodsQuery } from '@/types/goods'

// v1.8.75 / P1-2：params / data 由 any 收敛为具名类型（见 types/goods.d.ts）。
// 约束字段名与类型，不改变任何运行时行为。

export function loadAllGoods(params: GoodsQuery) {
  return request.get('/goods/loadAllGoods', { params })
}

export function addGoods(data: GoodsPayload) {
  return request.post('/goods/addGoods', data, { headers: { 'Content-Type': 'application/json' } })
}

export function updateGoods(data: GoodsPayload) {
  return request.post('/goods/updateGoods', data, { headers: { 'Content-Type': 'application/json' } })
}

export function deleteGoods(id: number) {
  return request.post('/goods/deleteGoods', null, { params: { id } })
}

export function loadAllGoodsForSelect() {
  return request.get('/goods/loadAllGoodsForSelect')
}

export function loadGoodsByProviderId(providerid: number, allStatus?: number) {
  return request.get('/goods/loadGoodsByProviderId', { params: { providerid, allStatus } })
}

export function updateGoodsAvailable(id: number, available: number) {
  return request.post('/goods/updateGoodsAvailable', null, { params: { id, available } })
}

export function checkProductCode(productcode: string, id?: number) {
  return request.get('/goods/checkProductCode', { params: { productcode, id } })
}

export function loadAllWarningGoods(limit = 50) {
  // v1.8.60 / PERF-01：服务端排序 + LIMIT。响应 count 为预警总数（角标与「查看全部」用），
  // data 为已排好序的 TopN（默认 50，与首页渲染上限一致）。
  return request.get('/goods/loadAllWarningGoods', { params: { limit } })
}

export function loadDashboardStats() {
  return request.get('/goods/loadDashboardStats')
}

export function loadRecentOperations() {
  return request.get('/goods/loadRecentOperations')
}

export function importGoods(data: { rows: string[][] }) {
  // v1.8.34（审查 P2-14）：批量导入上限 5000 行，可能超过全局默认 15s，放宽到 120s
  return request.post('/goods/importGoods', data, { headers: { 'Content-Type': 'application/json' }, timeout: 120000 })
}

export function exportGoodsTemplate() {
  return request.get('/goods/exportGoodsTemplate', { responseType: 'blob' })
}

/**
 * 出库 / 领料选货弹窗的「现有库存」数据源（v1.8.0 由 /stockBatch 迁入商品域）。
 *
 * <p><b>为什么迁过来</b>：原接口的库存数取自「Σ入库 − Σ出库」，而期初建账的库存没有入库单，
 * 该口径恒为 0 → 弹窗被 `HAVING stockNumber > 0` 过滤成空列表，用户无法通过界面开单。
 * 现改为账面库存（`bus_goods.number`），与出库守卫同源：
 * 弹窗显示的数字就是提交时后端会校验的数字。
 *
 * @param params { keyword, page, limit }
 */
export function loadCurrentStockForOutbound(params: { keyword?: string; page?: number; limit?: number }) {
  return request.get('/goods/loadCurrentStockForOutbound', { params })
}
