/**
 * v1.8.75 / P1-2：报表端点的查询/导出参数（替换 api/report.ts 中原有的 `params: any`）。
 *
 * <p>所有参数与后端 {@code ReportController} 的 {@code @RequestParam} 一一对应，
 * 且均为 `required = false` —— 传了才生效，不传走全量/默认口径。
 */

/** 统一万能查询（入库 + 出库流水合并）参数 */
export interface UnifiedQueryParams {
  goodsid?: number
  providerid?: number
  customerid?: number
  /** 起始时间（后端经 ReportScopeGuard 统一做区间闸门） */
  startTime?: string
  /** 结束时间（同上） */
  endTime?: string
  /** 流向：'in' 入库 / 'out' 出库 / '' 全部 */
  type?: string
  page?: number
  limit?: number
}

/** 月度金额汇总导出参数（与查询端点同参数、同口径） */
export interface MonthlySummaryExportParams {
  /** 年份（yyyy），不传 = 全部年份 */
  year?: string
}

/**
 * 透视汇总（供应商采购汇总 / 部门出库汇总）导出参数。
 *
 * <p>注意：后端同时接受 startDate+endDate 与 year+month 两套区间，
 * 页面传哪一套由当前筛选条件决定。
 */
export interface PivotExportParams {
  startDate?: string
  endDate?: string
  year?: string
  month?: string
}

/** 现有库存报表导出参数（keyword 对应页面搜索框，后端按同一口径过滤） */
export interface InventoryReportExportParams {
  keyword?: string
}

/** B2（2026-12-15）：供应商采购 / 部门出库「主体 × 12 月」透视行，两个页面共用 */
export interface PivotSummaryRow {
  name: string
  monthly: number[]
  totalAmount: number
}

/** 透视汇总查询响应（后端 {rows: [...]}，失败路径页面自行置空） */
export interface PivotSummaryResponse {
  rows?: PivotSummaryRow[]
}

/** el-table summary-method 入参：仅使用 columns 与 data 两列 */
export interface PivotSummaryMethodParam {
  columns: unknown[]
  data: PivotSummaryRow[]
}

/** B2：月度金额汇总行（后端 data 数组，含期初行） */
export interface MonthlySummaryRow {
  year: string
  month: string
  yearMonth: string
  purchaseAmount?: number | string
  outboundAmount?: number | string
  inventoryAmount?: number | string
  opening?: boolean
}

/** 月度金额汇总响应（合计字段由后端给出，页面不自行累加库存列） */
export interface MonthlySummaryResponse {
  data?: MonthlySummaryRow[]
  totalPurchase?: number
  totalOutbound?: number
  totalInventory?: number
}

/** 月度汇总 el-table summary-method 入参 */
export interface MonthlySummaryMethodParam {
  columns: Array<{ property?: string }>
  data: MonthlySummaryRow[]
}

/** B2：统一万能查询流水行 */
export interface UnifiedFlowRow {
  type: string
  billId?: string
  billTime?: string
  goodsName?: string
  partyName?: string
  number?: number | string
  amount?: number | string
  operatePerson?: string
}

/** 统一万能查询响应（DataGridView：data + count） */
export interface UnifiedFlowResponse {
  data?: UnifiedFlowRow[]
  count?: number
}

/** 统一查询 el-table summary-method 入参 */
export interface UnifiedFlowSummaryParam {
  columns: Array<{ property?: string }>
  data: UnifiedFlowRow[]
}
