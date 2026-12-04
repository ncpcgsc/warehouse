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
