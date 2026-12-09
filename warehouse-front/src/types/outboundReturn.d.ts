/** 部门退库记录实体（部门退给库房） */
export interface OutboundReturn {
  id: number
  customerid: number
  goodsid: number
  number: number
  salebackprice: number
  remark: string
  outboundReturnTime: string
  operateperson: string
  customername?: string
  goodsname?: string
}

/**
 * v1.8.75 / P1-2：列表查询参数（替换 api/outboundReturn.ts 中原有的 `params: any`）。
 *
 * <p>分页字段（page/limit）来自 DataGridView 约定，其余字段与 {@link OutboundReturn} 同名同义且全部可选
 * —— 后端 VO 对每个条件都是「传了才加 where」。
 */
export type OutboundReturnQuery = Partial<OutboundReturn> & {
  page?: number
  limit?: number
}

/**
 * v1.8.75 / P1-2：新增/修改提交体（替换 api/outboundReturn.ts 中原有的 `data: any`）。
 *
 * <p>用 `Partial` 约束「字段名与类型必须正确」，不要求填满：表单只提交用户填写的字段。
 */
export type OutboundReturnPayload = Partial<OutboundReturn>
