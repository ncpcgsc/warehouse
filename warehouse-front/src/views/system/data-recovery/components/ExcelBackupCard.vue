<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <div class="card-header-left">
          <el-icon class="card-header-icon"><FolderOpened /></el-icon>
          <span>数据备份与导入（Excel）</span>
        </div>
        <div class="card-header-actions">
          <el-button type="success" v-if="canExport" @click="handleExport" :loading="exporting">
            <el-icon><Download /></el-icon> 备份数据
          </el-button>
          <el-button type="danger" v-if="canImport" @click="handleImport" :loading="importing">
            <el-icon><Upload /></el-icon> 导入数据
          </el-button>
        </div>
      </div>
    </template>

    <el-alert
      title="本页所有操作仅超级管理员可用，使用前须再次输入登录密码"
      type="warning"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
    >
      备份、导入、恢复均为高危数据操作：进入本页后首次操作前会要求再次输入登录密码（刷新页面后需重新验证）；
      导入为覆盖式写入，恢复会用备份文件覆盖当前全部数据，两者均不可撤销；导入还须回填服务端生成的一次性确认码。
      导入/恢复前系统会自动生成当前库快照(pre-import_/pre-restore_时间戳.sql)，快照失败会中止操作，如需回退可在下方「从快照恢复」中选中该快照恢复。
    </el-alert>

    <el-alert
      title="「备份数据」导出全部业务数据为 Excel；「导入数据」从 D:\Dwarehouse\出入库管理系统2026.xlsx 覆盖写入"
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
    >
      备份保存到 D:\Dwarehouse\出入库管理系统-备份当天日期.xlsx（同名不覆盖，需确认）；导入为<b>覆盖式</b>——会清空现有出入库与库存数据后整体写入，
      失败自动回滚不留脏数据。导入后如界面数据未刷新，刷新页面即可——缓存由系统自动失效（30 分钟 TTL + 写操作后精准失效），无需手动同步。
    </el-alert>

    <el-alert
      title="本卡片不含快照文件列表"
      type="info"
      :closable="false"
      show-icon
    >
      SQL 快照清单（含内容预检与恢复入口）已统一收拢到下方<b>「从快照恢复」</b>卡片，并改为<b>按备份日期索引</b>：
      先选日期，再进入该日期的二级页挑选具体文件 —— 避免同一批备份在两处重复列出、口径不一致。
    </el-alert>
  </el-card>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { FolderOpened, Download, Upload } from '@element-plus/icons-vue'
import { exportExcel, importExcel, planImport } from '@/api/excel'

const props = defineProps<{
  canExport: boolean
  canImport: boolean
  ensurePasswordVerified: () => Promise<boolean>
}>()

const exporting = ref(false)
const importing = ref(false)

/** 备份数据：当日已存在时询问是否覆盖，确认后带 force 重导 */
const handleExport = async () => {
  if (!(await props.ensurePasswordVerified())) return

  exporting.value = true
  try {
    const res: any = await exportExcel(false)
    if (res.code !== 200) return
    // data.exists=true 表示当日备份已存在且未写入，询问是否覆盖
    if (res.data?.exists && !res.data?.overwrite) {
      try {
        await ElMessageBox.confirm(
          `当日备份文件已存在：\n${res.data.file}\n大小 ${res.data.sizeMB} MB，生成于 ${res.data.lastModified}\n确认覆盖吗？（历史备份建议先复制留存）`,
          '覆盖确认',
          { confirmButtonText: '覆盖', cancelButtonText: '取消', type: 'warning' }
        )
      } catch {
        return // 用户取消，保留原文件
      }
      const res2: any = await exportExcel(true)
      if (res2.code === 200) ElMessage.success(res2.msg || '备份成功')
      return
    }
    const rows = res.data?.rows
    const summary = rows
      ? '（' + Object.entries(rows).map(([k, v]) => `${k} ${v} 行`).join('，') + '）'
      : ''
    ElMessage.success(`${res.msg || '备份成功'}${summary}`)
  } catch {
    // 拦截器已提示错误
  } finally {
    exporting.value = false
  }
}

/** 导入数据：覆盖式导入，二次确认 + 输入"确认导入" */
const handleImport = async () => {
  if (!(await props.ensurePasswordVerified())) return

  try {
    await ElMessageBox.confirm(
      '确认要从 D:\\Dwarehouse\\出入库管理系统2026.xlsx 导入数据吗？\n这是覆盖式导入：现有出入库单据、商品、供应商、部门及库存结存将被清空后整体替换，操作不可撤销（导入前会自动生成 SQL 快照，可从「恢复」回退）。',
      '危险操作确认',
      { confirmButtonText: '继续', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }

  // 第一道闸门：每次导入都重新取一次性确认码，失败重试不会复用旧码
  let plan: any
  try {
    const { value: password } = await ElMessageBox.prompt(
      '即将覆盖导入全部业务数据，请输入当前账号的登录密码以生成一次性确认码',
      '导入身份验证',
      { confirmButtonText: '生成确认码', cancelButtonText: '取消', inputType: 'password', inputPlaceholder: '请输入登录密码' }
    )
    if (!password) return
    plan = await planImport(password)
    if (plan.code !== 200) return
  } catch {
    return
  }

  // 第二道闸门：回填服务端展示的 6 位确认码
  let code: string
  try {
    const { value } = await ElMessageBox.prompt(
      `请准确输入下面展示的 6 位确认码（有效期 ${Math.floor((plan.data?.expireSeconds || 600) / 60)} 分钟，仅可使用一次）\n\n【确认码】${plan.data?.confirmCode || ''}`,
      '导入确认',
      { confirmButtonText: '执行导入', cancelButtonText: '取消', inputPattern: /^\d{6}$/, inputErrorMessage: '请输入 6 位数字确认码' }
    )
    code = String(value).trim()
    if (!/^\d{6}$/.test(code)) return
  } catch {
    return
  }

  importing.value = true
  try {
    const res: any = await importExcel(code)
    if (res.code !== 200) return
    const d = res.data || {}
    const parts: string[] = []
    if (d.createdMaster) {
      for (const [t, n] of Object.entries(d.createdMaster)) parts.push(`${t} ${n} 条`)
    }
    if (d.bus_inport) parts.push(`入库单 ${d.bus_inport} 条`)
    if (d.bus_sales) parts.push(`出库单 ${d.bus_sales} 条`)
    if (d.bus_stock) parts.push(`库存结存 ${d.bus_stock} 条`)
    let msg = parts.length ? `导入完成：${parts.join('，')}` : (res.msg || '导入完成')
    if (d.snapshot) msg += `；已留快照 ${d.snapshot}`
    ElMessage.success(msg)
    if (d.fileNote) ElMessage.warning(d.fileNote)
    if (Array.isArray(d.notes) && d.notes.length) {
      ElMessage.warning({ message: d.notes.join('；'), duration: 8000, showClose: true })
    }
  } catch {
    // 拦截器已提示错误
  } finally {
    importing.value = false
  }
}
</script>

<style scoped lang="scss">
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-header-left {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  font-weight: 600;
  font-size: var(--font-size-lg);
  color: var(--text-primary);
}

.card-header-icon {
  color: var(--primary-color);
  font-size: 20px;
}

.card-header-actions {
  display: flex;
  gap: var(--spacing-sm);
}
</style>
