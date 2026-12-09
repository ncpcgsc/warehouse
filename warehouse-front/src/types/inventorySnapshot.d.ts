/**
 * v1.8.75 / P1-2：月末库存快照分页查询参数（替换 api/inventorySnapshot.ts 中原有的 `params: any`）。
 *
 * <p>对应后端 {@code InventorySnapshotController#loadAll} 的 5 个散参数
 * （snapshotDate / month / keyword / page / limit）。三者均为「传了才加 where」，
 * page/limit 由后端 PaginationUtil 夹紧。
 */
export interface InventorySnapshotQuery {
  /** 快照日期（yyyy-MM-dd，精确匹配） */
  snapshotDate?: string
  /** 月份前缀（yyyy-MM，likeRight 匹配） */
  month?: string
  /** 商品编码/名称关键字（后端转义 LIKE 通配符） */
  keyword?: string
  page?: number
  limit?: number
}
