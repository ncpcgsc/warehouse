/**
 * 调拨管理 API 封装
 *
 * <p><b>接口约定</b>：
 * <ul>
 *   <li>基础路径：{@code /transfer}（前端 request 基址自动拼接，如 {@code /api/transfer/...}）；</li>
 *   <li>响应约定：列表接口返回 {@code DataGridView}（{@code code=0, count, data}），
 *       写操作返回 {@code ResultObj}（{@code code=200|-1, msg}）；{@code code=-1} 时全局拦截器已弹窗；</li>
 *   <li><b>415 提醒</b>：{@code addTransfer} 提交对象数组（主表+明细），
 *       必须显式声明 {@code Content-Type: application/json}，否则会被 request.ts 转成 form 导致 415；</li>
 *   <li>状态值：0 待审核 / 1 已执行 / 2 已驳回（见后端 {@code TransferStatusEnum}）。</li>
 * </ul>
 *
 * <p><b>数据权限</b>：库管员/超管可见全部调拨单；普通部门用户后端强制收敛为
 * "调出方或调入方为本部门"的单据。
 */
import request from '@/utils/request'

/** 调拨单状态常量（与后端 TransferStatusEnum 对应） */
export const TransferStatus = {
  /** 待审核 */
  PENDING: 0,
  /** 已执行 */
  EXECUTED: 1,
  /** 已驳回 */
  REJECTED: 2
} as const

/** 调拨单（对应后端实体 Transfer + 查询时填充的部门名称） */
export interface TransferRecord {
  id: number
  /** 调出部门ID（bus_customer.id） */
  fromcustomerid: number | null
  /** 调入部门ID */
  tocustomerid: number | null
  /** 调出部门名称（查询填充） */
  fromcustomername?: string
  /** 调入部门名称（查询填充） */
  tocustomername?: string
  /** 申请人 */
  applyuser: string
  /** 申请时间 */
  applytime: string
  /** 状态：0待审核 1已执行 2已驳回 */
  status: number
  /** 审核人 */
  operateperson?: string
  /** 驳回原因 */
  rejectreason?: string
  remark?: string
}

/** 调拨明细行（对应后端实体 TransferItem） */
export interface TransferItemRecord {
  id?: number
  transferid?: number
  /** 商品ID */
  goodsid: number | null
  /** 调拨数量（>0） */
  number: number | null
  /** 商品编码（查询填充） */
  productcode?: string
  /** 商品名称（查询填充） */
  goodsname?: string
  /** 规格型号（查询填充） */
  size?: string
  remark?: string
}

/** 调拨单分页查询参数 */
export interface TransferQuery {
  page?: number
  limit?: number
  /** 按部门过滤（库管员视角可选） */
  customerid?: number
  /** 按状态过滤：0/1/2 */
  status?: number
}

/**
 * v1.8.75 / P1-2：发起调拨的提交体（替换原有的 `data: any`）。
 *
 * <p>后端 {@code TransferController#addTransfer(@RequestBody Transfer)} 接收「主表 + items 明细」，
 * 状态/申请人/申请时间由后端补默认值，前端只需提交用户填写部分。
 */
export interface TransferPayload {
  /** 调出部门（bus_customer.id） */
  fromcustomerid: number | null
  /** 调入部门 */
  tocustomerid: number | null
  remark?: string
  /** 明细（至少一行，数量必须 >0） */
  items: TransferItemRecord[]
}

/**
 * 分页查询调拨单
 * @param params 查询条件（page/limit/customerid/status）
 */
export function loadAllTransfer(params: TransferQuery) {
  return request.get('/transfer/loadAllTransfer', { params })
}

/**
 * 查询调拨单明细（含商品名称/编码/规格填充）
 * @param transferid 调拨单ID
 */
export function loadTransferItems(transferid: number) {
  return request.get('/transfer/loadTransferItems', { params: { transferid } })
}

/**
 * 发起调拨（含明细）
 * @param data 主表 + items 明细；必须显式声明 JSON 以避免 415
 */
export function addTransfer(data: TransferPayload) {
  return request.post('/transfer/addTransfer', data, { headers: { 'Content-Type': 'application/json' } })
}

/**
 * 库管员审核执行（仅"待审核"状态可执行，后端原子抢占防重复）
 * @param id 调拨单ID
 */
export function executeTransfer(id: number) {
  return request.post('/transfer/executeTransfer', null, { params: { id } })
}

/**
 * 库管员驳回（仅"待审核"状态可驳回）
 * @param id 调拨单ID
 * @param reason 驳回原因
 */
export function rejectTransfer(id: number, reason: string) {
  return request.post('/transfer/rejectTransfer', null, { params: { id, reason } })
}

/**
 * 删除调拨单（后端仅允许删除"待审核/已驳回"状态单据）
 * @param id 调拨单ID
 */
export function deleteTransfer(id: number) {
  return request.post('/transfer/deleteTransfer', null, { params: { id } })
}
