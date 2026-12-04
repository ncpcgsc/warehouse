import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { verifyExcelPassword } from '@/api/excel'

/**
 * v1.8.42：高危操作前置门（原 system/data-recovery/index.vue 页面级共享逻辑）。
 *
 * Excel 备份/导入、清空数据、快照恢复都需要同一套「首次操作前再次输入登录密码」的验证。
 * 抽出为共享 composable 后，拆分出的多个卡片组件可共用同一会话内的验证状态。
 */
export function useDataGuard() {
  /** 本次页面会话内是否已通过登录密码二次验证（刷新页面失效，需重新验证） */
  const passwordVerified = ref(false)
  /** 后端返回的确认码有效期（秒），用于页面提示 */
  const planExpireSeconds = ref(600)

  /**
   * 高危操作前置门：首次操作前要求再次输入登录密码。
   * 验证通过后在页面内存标记，避免同一会话内每次操作重复输入；
   * 刷新页面 = 重新验证（与"使用前需再次输入登录密码"的要求一致）。
   */
  const ensurePasswordVerified = async (): Promise<boolean> => {
    if (passwordVerified.value) return true
    let password: string
    try {
      const { value } = await ElMessageBox.prompt(
        '此为高危数据操作，请输入当前账号的登录密码以确认身份',
        '身份验证',
        {
          confirmButtonText: '验证',
          cancelButtonText: '取消',
          inputType: 'password',
          inputPlaceholder: '请输入登录密码',
          showClose: false
        }
      )
      password = value
    } catch {
      return false // 用户取消
    }
    if (!password) {
      ElMessage.warning('请输入登录密码')
      return false
    }
    try {
      const res: any = await verifyExcelPassword(password)
      if (res.code === 200) {
        passwordVerified.value = true
        ElMessage.success('身份验证通过')
        return true
      }
      return false // 拦截器已提示错误原因
    } catch {
      return false
    }
  }

  return {
    passwordVerified,
    planExpireSeconds,
    ensurePasswordVerified
  }
}
