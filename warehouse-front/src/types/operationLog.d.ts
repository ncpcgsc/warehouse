/** 操作审计日志实体（对应后端 bus_operation_log / OperationLogVo） */
export interface OperationLog {
  id: number
  /** 操作类型：添加 / 修改 / 删除 */
  type: string
  /** 模块名称（如「商品分类」「出库」） */
  module: string
  /** 操作描述 */
  description: string
  /** 操作人（未登录兜底为「未知用户」） */
  operateperson: string
  /** 操作时间（后端 Date，JSON 序列化后为字符串） */
  operatetime: string
}

/**
 * v1.8.75 / P1-2：操作日志分页查询参数（替换 api/operationLog.ts 中原有的 `params: any`）。
 *
 * <p>口径见后端 {@code OperationLogServiceImpl#buildCondition}：
 * type 等值、module / operateperson 前缀匹配（likeRight）、operatetime 闭区间 + 倒序。
 */
export type OperationLogQuery = Partial<OperationLog> & {
  page?: number
  limit?: number
  /** 起始时间（后端 @DateTimeFormat 为 yyyy-MM-dd HH:mm:ss） */
  startTime?: string
  /** 结束时间（同上） */
  endTime?: string
}
