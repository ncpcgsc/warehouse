export interface Inport {
  id: number
  providerid: number
  goodsid: number
  number: number
  inportprice: number
  paytype: string
  remark: string
  inporttime: string
  operateperson: string
  providername?: string
  goodsname?: string
}

/**
 * v1.8.75 / P1-2：列表查询参数（替换 api/inport.ts 中原有的 `params: any`）。
 *
 * <p>分页字段（page/limit）来自 DataGridView 约定，其余字段与 {@link Inport} 同名同义且全部可选
 * —— 后端 VO 对每个条件都是「传了才加 where」。
 */
export type InportQuery = Partial<Inport> & {
  page?: number
  limit?: number
}

/**
 * v1.8.75 / P1-2：新增/修改提交体（替换 api/inport.ts 中原有的 `data: any`）。
 *
 * <p>用 `Partial` 约束「字段名与类型必须正确」，不要求填满：表单只提交用户填写的字段。
 */
export type InportPayload = Partial<Inport>

/**
 * v1.8.84 / P2-5：入库页单条表单模型（CrudDialog 传入的 formData）。
 *
 * <p>与 {@link InportPayload} 的区别：新增时表单对象是空 `{}`，且 `number` / `inportprice`
 * 在用户填写前为 `null`（el-input-number 未输入时给 null），故字段全部可选且允许 null。
 */
export interface InportFormModel {
  id?: number | string
  providerid?: number | null
  goodsid?: number | null
  number?: number | null
  inportprice?: number | null
  paytype?: string
  remark?: string
  inporttime?: string
  operateperson?: string
}

/** v1.8.84 / P2-5：多商品入库提交响应（后端 BatchSaveResult） */
export interface InportBatchResult {
  code: number
  msg: string
  batchno: string
  rows: number
}

/** v1.8.84 / P2-5：按月份导入响应的 data 段（口径与出库页 OutboundImportData 一致） */
export interface InportImportData {
  success: number
  fail: number
  errors: Array<{ row: number; msg: string }>
  /** 本次覆盖清空的历史入库单条数 */
  purged?: number
  /** 本次涉及的月份（202604 形式） */
  months?: string[]
}

/** v1.8.84 / P2-5：批次明细行（loadInportBatch 返回：入库实体 + 批次号 + 规格型号） */
export interface InportBatchRow extends Inport {
  batchno?: string
  size?: string
}
