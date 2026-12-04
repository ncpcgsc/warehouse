/**
 * 触发浏览器下载一个 Blob（用于 Excel 导入/导出、盘存表留档等）
 */
export function downloadBlob(blob: Blob, fileName: string) {
  const url = window.URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  window.URL.revokeObjectURL(url)
}

/** 导出文件名用的 yyyyMMdd 日期标签（v1.8.57） */
export function excelDateTag(): string {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}`
}

/**
 * 下载报表 Excel（v1.8.57）。
 *
 * responseType='blob' 时，后端若返回未登录 / 业务异常，axios 依旧给出 Blob（内容是 JSON），
 * 直接 downloadBlob 会让用户得到一个打不开的 .xlsx。这里先校验类型与体积，
 * 抛错交给调用方统一提示；正常 xlsx 最小也在数 KB，阈值 100B 只用于拦截空响应。
 */
export function downloadExcelBlob(blob: Blob, fileName: string) {
  if (!blob || blob.size < 100) {
    throw new Error('服务端未返回有效的 Excel 文件（响应为空）')
  }
  const type = blob.type || ''
  if (type.includes('json') || type.includes('text')) {
    throw new Error('服务端未返回 Excel 文件，可能未登录或查询失败')
  }
  downloadBlob(blob, fileName)
}
