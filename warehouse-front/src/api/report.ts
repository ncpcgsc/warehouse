import request from '@/utils/request'
import type {
  InventoryReportExportParams,
  MonthlySummaryExportParams,
  PivotExportParams,
  UnifiedQueryParams
} from '@/types/report'

export function inportAnalysis(type: string, startDate: string, endDate: string) {
  return request.get('/report/inportAnalysis', { params: { type, startDate, endDate } })
}

export function outboundAnalysis(type: string, startDate: string, endDate: string) {
  return request.get('/report/outboundAnalysis', { params: { type, startDate, endDate } })
}

export function inportGoodsAnalysis(type: string, startDate: string, endDate: string) {
  return request.get('/report/inportGoodsAnalysis', { params: { type, startDate, endDate } })
}

export function outboundGoodsAnalysis(type: string, startDate: string, endDate: string) {
  return request.get('/report/outboundGoodsAnalysis', { params: { type, startDate, endDate } })
}

export function profitAnalysis(type: string, startDate: string, endDate: string) {
  return request.get('/report/profitAnalysis', { params: { type, startDate, endDate } })
}

/**
 * 现有库存报表：返回各商品当前结存数量、单价与在库金额（stockValue）
 */
export function inventoryReport() {
  return request.get('/report/inventoryReport')
}

/**
 * 统一万能查询：入库 + 出库 流水合并。
 * @param params goodsid / providerid / customerid / startTime / endTime / type(in|out|'') / page / limit
 */
export function unifiedQuery(params: UnifiedQueryParams) {
  return request.get('/report/unifiedQuery', { params })
}

// ─────────────────── v1.8.57 报表 Excel 导出（4 张二维表） ───────────────────
// 与查询端点同参数、同口径；后端按当前筛选条件生成 xlsx，含合计行。
// 大表导出放宽到 60s，避免全局 15s 超时截断（后端事务不受前端超时影响，但会误报失败）。

export function exportMonthlySummary(params: MonthlySummaryExportParams = {}) {
  return request.get('/report/exportMonthlySummary', { params, responseType: 'blob', timeout: 60000 })
}

export function exportProviderPurchaseSummary(params: PivotExportParams) {
  return request.get('/report/exportProviderPurchaseSummary', { params, responseType: 'blob', timeout: 60000 })
}

export function exportDeptOutboundSummary(params: PivotExportParams) {
  return request.get('/report/exportDeptOutboundSummary', { params, responseType: 'blob', timeout: 60000 })
}

export function exportInventoryReport(params: InventoryReportExportParams = {}) {
  return request.get('/report/exportInventoryReport', { params, responseType: 'blob', timeout: 60000 })
}
