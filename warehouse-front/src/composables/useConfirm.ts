import { ElMessageBox } from 'element-plus'

/**
 * 统一确认框封装（L4）。
 *
 * <p>背景：项目里大量 `await ElMessageBox.confirm(...)` 未包 try/catch ——
 * Element Plus 的 confirm 在用户点「取消/关闭」时是 <b>reject</b> 而非 resolve，
 * 这会让 async 处理函数抛出未捕获的 Promise rejection（控制台红色警告）。
 *
 * <p>本封装把「取消即 reject」收敛为「取消返回 false」的 boolean 语义：
 * 调用方只需 {@code if (!await confirm(...)) return}，取消路径显式、无副作用。
 *
 * <p>统一默认配置为 warning 类型 + 确定/取消文案，简化绝大多数的删除确认。
 */
export function useConfirm() {
  /**
   * 弹确认框。用户点「确定」返回 true，点「取消」/「关闭」返回 false（吞掉 reject）。
   *
   * @param message 提示正文
   * @param title   标题（缺省「提示」）
   * @param options 透传 ElMessageBox 的其它配置（如 confirmButtonText/type 等），覆盖默认值
   */
  const confirm = async (
    message: string,
    title = '提示',
    options: Record<string, unknown> = {},
  ): Promise<boolean> => {
    try {
      await ElMessageBox.confirm(message, title, {
        type: 'warning',
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        ...options,
      })
      return true
    } catch {
      // 用户取消或关闭弹窗：吞掉 reject，统一由 boolean 表达
      return false
    }
  }

  return { confirm }
}
