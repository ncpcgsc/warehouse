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
