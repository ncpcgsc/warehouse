/** 商品分类实体（对应后端 bus_category / CategoryVo） */
export interface Category {
  id: number
  /** 分类名称（后端 trim 后落库，且强制重名校验） */
  catename: string
  /** 可用标记：1 可用 / 0 停用（新增时后端强制置 1） */
  available: number
}

/**
 * v1.8.75 / P1-2：列表查询参数（替换 api/category.ts 中原有的 `params: any`）。
 *
 * <p>分页字段（page/limit）来自 DataGridView 约定；后端 `CategoryVo` 对每个条件
 * 都是「传了才加 where」，故全部可选。
 */
export type CategoryQuery = Partial<Category> & {
  page?: number
  limit?: number
}

/**
 * v1.8.75 / P1-2：新增/修改提交体（替换 api/category.ts 中原有的 `data: any`）。
 *
 * <p>用 `Partial` 约束「字段名与类型必须正确」，不要求填满：表单只提交用户填写的字段。
 */
export type CategoryPayload = Partial<Category>
