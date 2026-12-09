export interface Goods {
  id: number
  goodsname: string
  providerid: number
  categoryid: number
  productcode: string
  promitcode: string
  description: string
  size: string
  goodspackage: string
  price: number
  number: number
  dangernum: number
  goodsimg: string
  available: number
  attribute: string
  providername?: string
  categoryname?: string
}

/**
 * v1.8.75 / P1-2：商品列表查询参数（替换 api/goods.ts 中原有的 `params: any`）。
 *
 * <p>分页字段（page/limit）来自 DataGridView 约定，其余字段与 {@link Goods} 同名同义，
 * 全部可选 —— 后端 `GoodsVo` 对每个条件都是「传了才加 where」。
 */
export type GoodsQuery = Partial<Goods> & {
  page?: number
  limit?: number
}

/**
 * v1.8.75 / P1-2：商品新增/修改提交体。
 *
 * <p>用 `Partial` 而非 `Goods`：表单只提交用户填写的字段（新增时无 id、修改时 id 由路由给出），
 * 且 `price` 在现场可能为空。约束的是「字段名必须存在且类型正确」，不是「必须填满」。
 */
export type GoodsPayload = Partial<Goods>

