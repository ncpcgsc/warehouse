/** 部门领用出库记录实体 */
export interface Outbound {
  id: number
  customerid: number
  goodsid: number
  number: number
  saleprice: number
  remark: string
  salestime: string
  operateperson: string
  customername?: string
  goodsname?: string
  /** 发货部门（bus_customer.id，总库=999999）；为空/未传 = 由系统自动分配 */
  deptid?: number | null
  /** 发货部门名称（后端回填，仅用于展示） */
  deptname?: string
}

/**
 * v1.8.75 / P1-2：列表查询参数（替换 api/outbound.ts 中原有的 `params: any`）。
 *
 * <p>分页字段（page/limit）来自 DataGridView 约定，其余字段与 {@link Outbound} 同名同义且全部可选
 * —— 后端 VO 对每个条件都是「传了才加 where」。
 */
export type OutboundQuery = Partial<Outbound> & {
  page?: number
  limit?: number
}

/**
 * v1.8.75 / P1-2：新增/修改提交体（替换 api/outbound.ts 中原有的 `data: any`）。
 *
 * <p>用 `Partial` 约束「字段名与类型必须正确」，不要求填满：表单只提交用户填写的字段。
 */
export type OutboundPayload = Partial<Outbound>

/**
 * v1.8.75 / P1-2：批量出库明细行（对应后端 `OutboundBatchVo.Item`）。
 *
 * <p>注意：这是**独立契约**，与 {@link Outbound} 不是同一张表的行——批量接口一次提交
 * 「整单一份头 + 多行明细」，后端在同一事务内逐行落 `bus_sales`（每行一张 CK 单）。
 */
export interface OutboundBatchItem {
  /** 商品 ID（必填，商品必须存在） */
  goodsid: number
  /** 数量（必填，>0） */
  number: number
  /** 出库单价（可空：v1.8.58 起取加权平均入库价兜底；前端已强制要求非空） */
  saleprice?: number
  /** 行级备注（为空则用整单备注） */
  remark?: string
}

/**
 * v1.8.75 / P1-2：批量出库提交体（对应后端 `OutboundBatchVo`，替换原有的 `Partial<Outbound>`）。
 *
 * <p>此前 `addOutboundBatch` 误用 `OutboundPayload`，因 `Outbound` 无 `items` 字段，
 * 使 `vue-tsc` 报 TS2353；批量契约与单条契约必须分型，否则字段名拼错无法在编译期暴露。
 */
export interface OutboundBatchPayload {
  /** 领用部门（整单共用，必填） */
  customerid: number
  /** 发货仓位（整单共用，可空 = 自动分配：中心仓优先级联） */
  deptid?: number
  /** 付款方式（整单共用，空则后端取默认） */
  paytype?: string
  /** 出库时间（整单共用，空则取当前时间） */
  salestime?: string
  /** 整单备注（写入每行 remark，行级备注可覆盖） */
  remark?: string
  /** 商品明细（后端校验 1~100 行） */
  items: OutboundBatchItem[]
}

/** 出库选货弹窗：现有库存汇总行（/goods/loadCurrentStockForOutbound 返回，一行 = 一种物料） */
export interface OutboundStockRow {
  goodsId: number
  productcode?: string
  goodsname: string
  size?: string
  goodspackage?: string
  /** 现有库存数量（后端 BigDecimal 序列化为 number 或字符串，统一 Number() 归一） */
  stockNumber: number | string
  avgPrice?: number | null
  stockAmount?: number | null
}

/** 出库页单条表单模型（CrudDialog 传入的 formData，字段均为可选） */
export interface OutboundFormModel {
  id?: number | string
  customerid?: number | null
  deptid?: number | null
  goodsid?: number | null
  number?: number | null
  saleprice?: number | null
  remark?: string
  salestime?: string
  operateperson?: string
}

/** 批量出库提交响应（BatchSaveResult） */
export interface OutboundBatchResult {
  code: number
  msg: string
  batchno: string
  rows: number
}

/** 按月份导入响应的 data 段 */
export interface OutboundImportData {
  success: number
  fail: number
  errors: Array<{ row: number; msg: string }>
  purged?: number
  months?: string[]
}

/** 批次明细行（loadOutboundBatch 返回：出库实体 + 批次号 + 规格型号） */
export interface OutboundBatchRow extends Outbound {
  batchno?: string
  size?: string
}
