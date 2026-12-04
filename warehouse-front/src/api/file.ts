import request from '@/utils/request'

/** 图片缩略图 URL（通过 /file/showImageByPath 展示） */
export function getImageUrl(path: string): string {
  const base = import.meta.env.VITE_API_BASE_URL ?? '/api'
  return base + '/file/showImageByPath?path=' + encodeURIComponent(path)
}

/**
 * 通用 Excel 解析（导入预览）：上传 xlsx/xls，返回 {headers, rows}
 * @param file 待解析的 Excel 文件
 * @param mode 模板类型 provider|goods
 */
export function parseExcel(file: File, mode: string) {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('mode', mode)
  return request.post('/file/parseExcel', formData)
}