<template>
  <el-card style="margin-top:16px">
    <template #header>
      <div class="card-header">
        <div class="card-header-left">
          <el-icon class="card-header-icon" style="color:var(--danger-color)"><Delete /></el-icon>
          <span>清空数据（业务数据清零）</span>
        </div>
      </div>
    </template>

    <el-alert
      title="危险：本操作将清空全部交易数据与主数据，且不可通过「撤销」恢复"
      type="error"
      :closable="false"
      show-icon
      style="margin-bottom:12px"
    >
      清空前系统会<b>强制</b>生成一份全库 SQL 快照（pre-purge_时间戳.sql）；
      若快照生成失败，清空将<b>自动中止</b>。误清后可到下方「从快照恢复」中，按<b>当天日期</b>进入二级页选中该快照「恢复」。
    </el-alert>

    <el-row :gutter="16">
      <el-col :span="12">
        <h3 class="purge-subtitle">操作步骤</h3>
        <ol class="purge-steps">
          <li>确认上方「数据库连接配置」中的<b>库名</b>正是要清空的库。</li>
          <li>在右侧<b>勾选</b>要清除的数据类别（可多选；入库/出库任一项即联动全部交易与库存）。</li>
          <li>点击「开始清空」，<b>输入登录密码</b>（第一道闸门）。</li>
          <li>页面展示 <b>6 位一次性确认码</b>与本次将清除的明细，回填该码确认（第二道闸门）。</li>
          <li>系统强制生成全库快照后执行清空，完成后展示各类清除结果。</li>
        </ol>
        <div class="purge-actions">
          <el-button type="danger" :disabled="purging || selectedTargets.length === 0" @click="startPurge">
            <el-icon><Delete /></el-icon> 开始清空
          </el-button>
          <el-button link type="primary" @click="loadDbConfig" :loading="configLoading">刷新行数</el-button>
        </div>
      </el-col>

      <el-col :span="12">
        <h3 class="purge-subtitle">
          选择要清除的数据（{{ selectedTargets.length }}/{{ purgeTargets.length }} 类）
        </h3>
        <el-checkbox-group v-model="selectedTargets" class="purge-target-group">
          <el-checkbox
            v-for="t in purgeTargets"
            :key="t.key"
            :value="t.key"
            class="purge-target-item"
          >
            <span class="purge-target-name">{{ t.name }}</span>
            <span class="purge-target-rows" :class="{ 'has-rows': t.rows > 0 }">
              {{ t.rows < 0 ? '查询失败' : t.rows + ' 行' }}
            </span>
            <el-tag v-if="t.linked" type="warning" size="small" effect="plain">联动</el-tag>
          </el-checkbox>
        </el-checkbox-group>

        <el-alert
          v-if="selectedTargets.includes('inport') || selectedTargets.includes('sales')"
          title="入库与出库明细将一并清除"
          type="warning"
          :closable="false"
          show-icon
          style="margin-top:10px"
        >
          勾选「入库明细」或「出库明细」任一项，将联动清空<b>全部出入库明细、部门结存、库存流水</b>，
          并把商品库存数量归零（否则会留下引用已清零商品的悬空单据）。
        </el-alert>

        <h3 class="purge-subtitle">注意事项</h3>
        <ul class="purge-notes">
          <li><b>不在清空范围内</b>：月末库存快照等历史留档、sys_* 用户/角色/权限/菜单与日志。</li>
          <li>清除产品/供应商/部门等主数据前会做<b>引用守卫</b>：仍被单据或结存引用时将被拒绝。</li>
          <li>清空后账本恒等式两侧均为 0；如需重建数据，可用「导入数据」从 Excel 覆盖写回。</li>
          <li>清空过程中请勿刷新或关闭页面；成功后刷新页面即可看到最新数据（缓存自动失效，无需手动同步）。</li>
          <li>确认码有效期 {{ planExpireSecondsLocal / 60 }} 分钟且仅可使用一次，超时需重新输入登录密码。</li>
        </ul>
      </el-col>
    </el-row>
  </el-card>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete } from '@element-plus/icons-vue'
import { createPurgePlan, executePurge } from '@/api/purge'
import type { DbConfig, PurgeTarget } from '@/composables/usePurgeConfig'

const props = defineProps<{
  dbConfig: DbConfig | null
  purgeTargets: PurgeTarget[]
  planExpireSeconds: number
  ensurePasswordVerified: () => Promise<boolean>
  loadDbConfig: () => Promise<void>
  configLoading: boolean
}>()

const emit = defineEmits<{
  (e: 'update:purgeTargets', value: PurgeTarget[]): void
  (e: 'update:planExpireSeconds', value: number): void
}>()

const planExpireSecondsLocal = computed({
  get: () => props.planExpireSeconds,
  set: (v) => emit('update:planExpireSeconds', v)
})

/** 勾选的清除目标 key（inport/sales/goods/provider/customer） */
const selectedTargets = ref<string[]>([])
const purging = ref(false)

/**
 * 清空数据第一道闸门：输入登录密码 → 生成 6 位一次性确认码。
 * 与备份/导入共用一个 passwordVerified 标记，但清空额外要求回填确认码。
 * v1.8.41：细化为五类多选清除，勾选入库/出库任一项联动清全部交易+库存归零。
 */
const startPurge = async () => {
  // 必须先勾选至少一类要清除的数据
  if (selectedTargets.value.length === 0) {
    ElMessage.warning('请先在右侧勾选至少一类要清除的数据')
    return
  }
  if (!(await props.ensurePasswordVerified())) return

  let password = ''
  try {
    const { value } = await ElMessageBox.prompt(
      '即将清除已勾选的数据类别，请输入当前账号的登录密码以生成一次性确认码',
      '身份验证（第 1 道闸门）',
      {
        confirmButtonText: '生成确认码',
        cancelButtonText: '取消',
        inputType: 'password',
        inputPlaceholder: '请输入登录密码',
        showClose: false
      }
    )
    password = value
  } catch {
    return // 用户取消
  }
  if (!password) {
    ElMessage.warning('请输入登录密码')
    return
  }

  let plan: any = null
  try {
    const res: any = await createPurgePlan(password)
    if (res?.code === 200) plan = res.data
  } catch {
    return
  }
  if (!plan) return

  planExpireSecondsLocal.value = Number(plan.expireSeconds) || 600
  if (Array.isArray(plan.targets)) emit('update:purgeTargets', plan.targets)

  // 第二道闸门：展示确认码 + 已勾选目标明细（含联动提示），要求回填确认码
  const selectedLines = props.purgeTargets
    .filter((t) => selectedTargets.value.includes(t.key))
    .map((t) => {
      const linkNote = t.linked ? '（联动：清空出入库明细与库存）' : ''
      return `· ${t.name}${linkNote}　当前 ${t.rows} 行`
    })
    .join('\n')
  try {
    const { value } = await ElMessageBox.prompt(
      `请准确输入下面展示的 6 位确认码（有效期 ${planExpireSecondsLocal.value / 60} 分钟，仅可使用一次）\n\n` +
        `【确认码】${plan.confirmCode}\n\n` +
        `【本次将清除】\n${selectedLines}\n\n` +
        `系统将强制生成全库快照后执行清空，操作不可撤销。`,
      '危险操作确认（第 2 道闸门）',
      {
        confirmButtonText: '我已了解，执行清空',
        cancelButtonText: '取消',
        inputType: 'text',
        inputPlaceholder: '请输入 6 位确认码',
        inputPattern: /^\d{6}$/,
        inputErrorMessage: '请输入 6 位数字确认码',
        showClose: false,
        customClass: 'purge-confirm-box'
      }
    )
    if (String(value).trim() !== String(plan.confirmCode)) {
      ElMessage.error('确认码不匹配，已取消')
      return
    }
  } catch {
    return // 用户取消
  }

  purging.value = true
  try {
    const res: any = await executePurge(String(plan.confirmCode), selectedTargets.value)
    if (res?.code !== 200) return
    const d = res.data || {}
    const cleared = Object.entries(d.cleared || {})
      .map(([t, n]) => `${t} ${n} 行`)
      .join('，')
    let msg = `清空完成：${cleared}`
    if (d.goodsNumberZeroed) msg += '；商品库存数量已归零'
    if (d.snapshot) msg += `；已留快照 ${d.snapshot}`
    ElMessage.success(msg)
    selectedTargets.value = []
    await props.loadDbConfig()
  } catch {
    // 拦截器已提示错误
  } finally {
    purging.value = false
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

/* ---------- v1.8.24 清空数据区块 ---------- */
.purge-subtitle {
  margin: 4px 0 10px;
  font-size: var(--font-size-base);
  font-weight: 600;
  color: var(--text-primary);
}

.purge-steps {
  margin: 0 0 12px;
  padding-left: 20px;
  color: var(--text-regular);
  font-size: var(--font-size-sm);
  line-height: 1.9;
}

.purge-steps li {
  margin: 2px 0;
}

.purge-notes {
  margin: 0;
  padding-left: 20px;
  color: var(--text-regular);
  font-size: var(--font-size-sm);
  line-height: 1.9;
}

.purge-actions {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  margin-top: 4px;
}

/* ---------- v1.8.41 五类清除目标多选 ---------- */
.purge-target-group {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.purge-target-item {
  width: 100%;
  margin-right: 0;
  padding: 6px 10px;
  border: 1px solid var(--border-light, #e4e7ed);
  border-radius: var(--border-radius-md, 6px);
  background-color: var(--bg-secondary, #fafafa);
  height: auto;
  white-space: normal;
}

.purge-target-item:hover {
  border-color: var(--primary-color);
}

.purge-target-name {
  font-weight: 600;
  color: var(--text-primary);
  margin-right: 8px;
}

.purge-target-rows {
  font-size: 12px;
  color: #909399;
  margin-right: 8px;
}

.purge-target-rows.has-rows {
  color: var(--danger-color);
  font-weight: 600;
}

/* 确认码弹窗：码与表清单用等宽字体，避免看错数字 */
:deep(.purge-confirm-box) {
  width: 560px;
}

:deep(.purge-confirm-box .el-message-box__message) {
  white-space: pre-wrap;
  font-size: 13px;
  line-height: 1.7;
}
</style>
