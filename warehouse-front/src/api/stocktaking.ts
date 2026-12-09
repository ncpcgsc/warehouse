/**
 * 盘点管理 API 封装
 *
 * <p><b>接口约定</b>：
 * <ul>
 *   <li>基础路径：{@code /stocktaking}（前端 request 基址自动拼接，如 {@code /api/stocktaking/...}）；</li>
 *   <li>响应约定：列表接口返回 {@code DataGridView}（{@code code=0, count, data}），
 *       写操作返回 {@code ResultObj}（{@code code=200|-1, msg}）；{@code code=-1} 时全局拦截器已弹窗；</li>
 *   <li><b>415 提醒</b>：{@code addStocktaking} 提交对象（仅主表信息，明细由后端建单快照自动生成），
 *       必须显式声明 {@code Content-Type: application/json}，否则会被 request.ts 转成 form 导致 415；</li>
 *   <li>状态值：0 草稿 / 1 待审核 / 2 已审核(已调账) / 3 已作废（见后端 {@code StocktakingStatusEnum}）。</li>
 * </ul>
 *
 * <p><b>业务语义</b>：盘点是本系统唯一会真实调整全局库存的功能 —— 建单时对全部商品
 * （含 0 库存商品，因此能发现盘盈）做账面数量快照，录入实盘数并提交后，库管员审核时按
 * {@code 盈亏差额 = 实盘 - 账面} 原子调账；作废单据不调整库存。
 */
import request from '@/utils/request'

/** 盘点单状态常量（与后端 StocktakingStatusEnum 对应） */
export const StocktakingStatus = {
  /** 草稿：建单完成快照，录入实盘数中 */
  DRAFT: 0,
  /** 待审核：已提交，等待库管员审核调账 */
  SUBMITTED: 1,
  /** 已审核：已按盈亏调账（终态） */
  AUDITED: 2,
  /** 已作废：不调整库存（终态） */
  VOID: 3
} as const

/** 盘点单主表（对应后端实体 Stocktaking） */
export interface StocktakingRecord {
  id: number
  /** 盘点名称（如"2026年9月月度盘点"） */
  title: string
  /** 盘点人姓名 */
  stockuser: string
  /** 盘点时间 */
  stocktime: string
  /** 状态：0草稿 1待审核 2已审核 3已作废 */
  status: number
  /** 审核/作废人（库管员） */
  operateperson?: string | null
  /** 审核/作废时间 */
  confirmtime?: string | null
  remark?: string | null
}

/** 盘点明细行（对应后端实体 StocktakingItem） */
export interface StocktakingItemRecord {
  id: number
  /** 盘点单ID（bus_stocktaking.id） */
  stocktakingid?: number
  /** 商品ID */
  goodsid: number
  /** 商品编码快照 */
  productcode?: string
  /** 商品名称快照 */
  goodsname?: string
  /** 规格型号快照 */
  size?: string
  /** 账面数量（建单瞬间快照，永不变） */
  booknumber: number
  /** 实盘数量（null = 尚未录入） */
  realnumber?: number | null
  /** 盈亏数量（审核后填充，= 实盘 - 账面，正盈负亏） */
  diffnumber?: number | null
  remark?: string | null
}

/** 盘点单分页查询参数 */
export interface StocktakingQuery {
  page?: number
  limit?: number
  /** 按状态过滤：0/1/2/3 */
  status?: number
}

/**
 * v1.8.75 / P1-2：发起盘点的提交体（替换原有的 `data: any`）。
 *
 * <p>后端 {@code StocktakingController#addStocktaking(@RequestBody Stocktaking)} 只取主表信息，
 * 明细（全部商品的账面快照）由后端建单时自动生成，前端**不得**传 items。
 */
export interface StocktakingPayload {
  /** 盘点名称（如「2026年9月月度盘点」），必填 */
  title: string
  remark?: string
}

/**
 * 分页查询盘点单
 * @param params 查询条件（page/limit/status）
 */
export function loadAllStocktaking(params: StocktakingQuery) {
  return request.get('/stocktaking/loadAllStocktaking', { params })
}

/**
 * 查询盘点单明细（含账面快照，草稿态可录入实盘数）
 * @param stocktakingid 盘点单ID
 */
export function loadStocktakingItems(stocktakingid: number) {
  return request.get('/stocktaking/loadStocktakingItems', { params: { stocktakingid } })
}

/**
 * 发起盘点（仅需主表信息；后端会对全部商品拍账面快照生成明细）
 * @param data 主表信息 { title, remark }；必须显式声明 JSON 以避免 415
 */
export function addStocktaking(data: StocktakingPayload) {
  return request.post('/stocktaking/addStocktaking', data, { headers: { 'Content-Type': 'application/json' } })
}

/**
 * 录入单行实盘数量（仅草稿态可操作）
 * @param id 盘点单ID
 * @param itemId 明细行ID
 * @param realNumber 实盘数量（>=0）
 */
export function updateRealNumber(id: number, itemId: number, realNumber: number) {
  return request.post('/stocktaking/updateRealNumber', null, { params: { id, itemId, realNumber } })
}

/**
 * 未盘明细按账面数量填充（仅 realnumber 为空的行，已录入行保持不变；仅草稿状态）
 * @param id 盘点单ID
 */
export function fillRealNumberByBook(id: number) {
  return request.post('/stocktaking/updateRealNumberByBook', null, { params: { id } })
}

/**
 * 提交盘点（草稿 → 待审核；要求全部明细已录入实盘数）
 * @param id 盘点单ID
 */
export function submitStocktaking(id: number) {
  return request.post('/stocktaking/submitStocktaking', null, { params: { id } })
}

/**
 * 库管员审核调账（待审核 → 已审核；按盈亏差额原子调库，仅"待审核"可审，防重复）
 * @param id 盘点单ID
 */
export function auditStocktaking(id: number) {
  return request.post('/stocktaking/auditStocktaking', null, { params: { id } })
}

/**
 * 作废盘点（草稿/待审核 → 已作废；不调整库存，已审核单据不可作废）
 * @param id 盘点单ID
 */
export function voidStocktaking(id: number) {
  return request.post('/stocktaking/voidStocktaking', null, { params: { id } })
}

/**
 * 删除盘点单（后端仅允许删除草稿态单据）
 * @param id 盘点单ID
 */
export function deleteStocktaking(id: number) {
  return request.post('/stocktaking/deleteStocktaking', null, { params: { id } })
}
