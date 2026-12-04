export interface User {
  id: number
  name: string
  loginname: string
  pwd?: string
  address: string
  sex: number
  remark: string
  deptid: number
  customerid?: number
  customername?: string
  hiredate: string
  mgr: number
  available: number
  ordernum: number
  type: number
  imgpath: string
  salt?: string
  leadername?: string
  deptname?: string
}
