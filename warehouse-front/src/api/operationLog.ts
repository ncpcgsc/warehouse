import request from '@/utils/request'
import type { OperationLogQuery } from '@/types/operationLog'

export function loadAllOperationLog(params: OperationLogQuery) {
  return request.get('/operationLog/loadAllOperationLog', { params })
}
