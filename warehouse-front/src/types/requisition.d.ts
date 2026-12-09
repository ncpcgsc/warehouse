/** 出库申请单明细行（对应后端 bus_requisition_item / RequisitionItem） */
export interface RequisitionItem {
  id?: number
  /** 申请单 ID（新增时由后端回填） */
  requisitionid?: number
  goodsid: number
  /** 申请数量（BigDecimal） */
  number: number
  /** 出库单价（可空） */
  saleprice?: number | null
  remark?: string
  /** 以下三项由后端批量回填，仅用于展示 */
  goodsname?: string
  size?: string
  productcode?: string
}

/** 出库申请单主表（对应后端 bus_requisition / Requisition） */
export interface Requisition {
  id: number
  /** 领用部门（bus_customer.id） */
  customerid: number
  /** 申请人姓名 */
  applyuser: string
  /** 申请时间 */
  applytime: string
  /** 状态：0 待确认 / 1 已出库 / 2 已驳回 */
  status: number
  /** 确认/驳回人（库管员） */
  operateperson?: string | null
  /** 确认/驳回时间 */
  confirmtime?: string | null
  rejectreason?: string | null
  remark?: string | null
  /** 领用部门名称（后端回填，仅用于展示） */
  customername?: string
  items?: RequisitionItem[]
}

/**
 * v1.8.75 / P1-2：申请单分页查询参数（替换 api/requisition.ts 中原有的 `params: any`）。
 *
 * <p>口径见后端 {@code RequisitionServiceImpl#loadAllRequisition}：库管员/超管可按
 * customerid 过滤，普通部门用户被后端强制收敛为本部门（传了也无效）。
 */
export type RequisitionQuery = Partial<Requisition> & {
  page?: number
  limit?: number
  /** 起始日期（后端 @DateTimeFormat 为 yyyy-MM-dd） */
  startTime?: string
  /** 结束日期（同上） */
  endTime?: string
}

/**
 * v1.8.75 / P1-2：提交出库申请单（含明细）的请求体（替换 api/requisition.ts 中原有的 `data: any`）。
 *
 * <p>对应后端 {@code RequisitionController#addRequisition(@RequestBody Requisition)}：
 * 主表字段 + `items` 明细数组同事务落库。`items` 必填（空数组后端会拒绝），
 * 其余字段由后端补默认值（applytime / status）。
 */
export type RequisitionPayload = Omit<Partial<Requisition>, 'items'> & {
  items: RequisitionItem[]
}
