<template>
  <el-card style="margin-top:16px">
    <template #header>
      <div class="card-header">
        <div class="card-header-left">
          <el-icon class="card-header-icon" style="color:var(--warning-color)"><RefreshLeft /></el-icon>
          <span>从快照恢复（用快照覆盖当前库）</span>
        </div>
        <div class="card-header-actions">
          <el-button type="primary" @click="loadSnapshots" :loading="snapshotLoading">
            <el-icon><Refresh /></el-icon> 刷新快照列表
          </el-button>
        </div>
      </div>
    </template>

    <el-alert
      title="危险：恢复会用快照内容覆盖当前库的 7 张表，且不可撤销"
      type="error"
      :closable="false"
      show-icon
      style="margin-bottom:12px"
    >
      与「清空数据」同级的三道闸门：① 输入登录密码 → ② 回填服务端生成的 <b>6 位一次性确认码</b> →
      ③ 系统<b>强制</b>生成「恢复前快照」（pre-restore_时间戳.sql）；快照生成失败将<b>自动中止</b>，当前库一个字节都不会被改动。
      快照清单按<b>备份日期</b>分组展示：先选日期，再进入二级页挑选具体文件；「内容预检」列直接解析快照文件里关键表的行数，
      用于识别「点一次就丢光数据」的测试态小快照。二级页还支持<b>批量整理</b>：删除不必要的测试态快照
      （只删磁盘文件、不改动数据库；服务端强制保留「至少一份快照 + 至少一份完整备份」）。
    </el-alert>

    <!-- ---------- 一级：快照日期索引 ---------- -->
    <template v-if="!activeDate">
      <el-row :gutter="16">
        <el-col :span="12">
          <h3 class="snapshot-subtitle">操作步骤</h3>
          <ol class="snapshot-steps">
            <li>确认上方「数据库连接配置」中的<b>库名</b>正是要恢复的库。</li>
            <li>在下表按<b>日期</b>找到目标快照所在的批次，点击日期（或「查看文件」）进入<b>该日期的二级页面</b>。</li>
            <li>在二级页核对目标文件的<b>「快照 / 当前」</b>行数对比与「来源」标签（清空前 / 导入前 / 恢复前 / 测试态）。</li>
            <li>点击该行「恢复」，<b>输入登录密码</b>（第 1 道闸门）。</li>
            <li>页面展示 <b>6 位一次性确认码</b>与本次覆盖明细，回填该码（第 2 道闸门）。</li>
            <li>若该快照被判为「数据缩水」，还需再确认一次风险；随后生成恢复前快照并执行恢复（第 3 道闸门）。</li>
            <li>某天累积了<b>测试态 / 数据缩水</b>的快照时，在二级页用<b>「智能勾选可清理」</b>批量整理删除（不可恢复，见下方注意事项）。</li>
          </ol>
        </el-col>
        <el-col :span="12">
          <h3 class="snapshot-subtitle">注意事项</h3>
          <ul class="snapshot-notes">
            <li><b>优先选「清空前」来源</b>的快照 —— 误清后它是唯一能还原完整数据的一份。</li>
            <li>标红<b>「数据缩水」</b>的行是测试态小快照（例如只有 2 个产品），恢复它会丢掉几乎所有数据。</li>
            <li>日期索引里的「内容风险」是该日期下<b>高风险文件数</b>；点进二级页才能看到具体是哪些文件。</li>
            <li>索引里的<b>「可清理」</b>是该日期下可被整理删除的份数（测试态 / 数据缩水）；整理在二级页进行，删除<b>不可恢复</b>。</li>
            <li>恢复前快照的文件名会在执行结果中返回；误恢复时用它再恢复一次即可回到操作前状态。</li>
            <li>恢复过程中请勿刷新或关闭页面；完成后刷新页面即可看到最新数据（缓存自动失效，无需手动同步）。</li>
            <li>确认码有效期 {{ planExpireSeconds / 60 }} 分钟且仅可使用一次；恢复成功后本页会自动刷新。</li>
          </ul>
        </el-col>
      </el-row>

      <h3 class="snapshot-section-title">
        <el-icon><Clock /></el-icon>
        快照日期索引（共 {{ snapshotDates.length }} 个日期 / {{ snapshotRows.length }} 份快照，点击日期查看该日期的全部快照文件）
      </h3>
      <el-table :data="snapshotDates" v-loading="snapshotLoading" border stripe size="small">
        <el-table-column label="日期" width="150">
          <template #default="{ row }">
            <el-button type="primary" link @click="openDate(row.date)">{{ row.date }}</el-button>
          </template>
        </el-table-column>
        <el-table-column label="快照文件" width="110" align="right">
          <template #default="{ row }">{{ row.count }} 个</template>
        </el-table-column>
        <el-table-column label="合计大小(MB)" width="140" align="right">
          <template #default="{ row }">{{ row.sizeMB.toFixed(2) }}</template>
        </el-table-column>
        <el-table-column label="来源" min-width="190">
          <template #default="{ row }">
            <el-tag
              v-for="k in row.kinds"
              :key="k"
              :type="kindTagType(k)"
              size="small"
              style="margin-right:4px"
            >{{ kindLabel(k) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="内容风险" width="160">
          <template #default="{ row }">
            <el-tag v-if="row.highRisk > 0" type="danger" size="small">{{ row.highRisk }} 份数据缩水</el-tag>
            <el-tag v-else type="success" size="small">正常</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="可清理" width="130">
          <template #default="{ row }">
            <el-tag v-if="row.tidyable > 0" type="warning" size="small">{{ row.tidyable }} 份可整理</el-tag>
            <span v-else style="color:#909399;font-size:12px">—</span>
          </template>
        </el-table-column>
        <el-table-column prop="latest" label="最近备份时间" width="170" />
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link @click="openDate(row.date)">查看文件</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="!snapshotLoading && snapshotDates.length === 0" style="text-align:center;color:#999;padding:16px">
        暂无快照文件（备份在系统退出时自动生成，见 backup 目录）
      </div>
      <div v-if="snapshotNote" class="snapshot-note">{{ snapshotNote }}</div>
    </template>

    <!-- ---------- 二级：某日期下的全部快照文件 ---------- -->
    <template v-else>
      <el-page-header class="snapshot-detail-header" title="返回日期列表" @back="closeDate">
        <template #content>
          <span class="snapshot-detail-title">{{ activeDate }} 的快照文件</span>
          <span class="snapshot-detail-meta">
            共 {{ activeFiles.length }} 个 ／ 合计 {{ activeSizeMB.toFixed(2) }} MB
            <template v-if="activeHighRisk > 0">
              　·　<b class="snapshot-detail-warn">{{ activeHighRisk }} 份高风险（数据缩水）</b>
            </template>
          </span>
        </template>
        <template #extra>
          <el-button link type="primary" @click="loadSnapshots" :loading="snapshotLoading">刷新</el-button>
        </template>
      </el-page-header>

      <el-alert
        v-if="activeHighRisk > 0"
        :title="`该日期有 ${activeHighRisk} 份快照被判定为「数据缩水」，恢复它会大幅减少数据`"
        type="error"
        :closable="false"
        show-icon
        style="margin-bottom:12px"
      >
        标红整行的是测试态小快照。点「恢复」前请先核对「快照 / 当前」四表行数对比，确认它不是"点一次就丢光数据"的那一份。
      </el-alert>

      <!-- v1.8.28：快照整理（删除不必要的快照文件） -->
      <div class="snapshot-tidy-bar">
        <div class="snapshot-tidy-left">
          <el-button size="small" type="warning" plain @click="selectTidyCandidates">
            <el-icon><MagicStick /></el-icon> 智能勾选可清理
          </el-button>
          <el-button size="small" :disabled="selectedRows.length === 0" @click="clearSelection">清空选择</el-button>
          <span class="snapshot-tidy-info">
            已选 <b>{{ selectedRows.length }}</b> 份
            <template v-if="selectedRows.length > 0">
              　／　将释放 <b>{{ selectedMB.toFixed(2) }}</b> MB
              <template v-if="selectedFullCount > 0">
                　／　<span class="snapshot-tidy-warn">含完整备份 {{ selectedFullCount }} 份</span>
              </template>
            </template>
          </span>
        </div>
        <el-button
          size="small"
          type="danger"
          :disabled="selectedRows.length === 0 || tidying"
          :loading="tidying"
          @click="handleTidy"
        >
          <el-icon><Delete /></el-icon> 删除选中快照
        </el-button>
      </div>
      <div class="snapshot-tidy-hint">
        整理只删除备份目录里的 .sql 文件，<b>不改动数据库</b>；服务端强制保留「至少一份快照 + 至少一份完整备份」，
        标「保留」的行不可勾选（悬停标签查看原因）。
      </div>

      <el-table
        ref="snapshotTableRef"
        :data="activeFiles"
        v-loading="snapshotLoading"
        border
        stripe
        size="small"
        max-height="460"
        :row-class-name="snapshotRowClass"
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" width="46" :selectable="isRowSelectable" />
        <el-table-column label="快照文件" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.name }}</span>
            <el-tooltip v-if="row.deletable === false" :content="row.deletableNote" placement="top">
              <el-tag type="warning" size="small" effect="plain" style="margin-left:6px">保留</el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column prop="sizeMB" label="大小(MB)" width="95" align="right" />
        <el-table-column prop="lastModified" label="备份时间" width="155" />
        <el-table-column label="来源" width="120">
          <template #default="{ row }">
            <el-tooltip :content="row.kindNote" placement="top">
              <el-tag :type="kindTagType(row.kind)" size="small">{{ kindLabel(row.kind) }}</el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column
          v-for="c in precheckCols"
          :key="c.key"
          :label="c.label"
          width="100"
          align="center"
        >
          <template #default="{ row }">
            <div class="precheck-cell">
              <span :style="precheckStyle(row, c.key)">{{ precheckText(row, c.key) }}</span>
              <span class="precheck-cur">{{ currentText(c.key) }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="风险" width="92">
          <template #default="{ row }">
            <el-tooltip :content="row.riskNote || row.precheckNote || '未检测到数据缩水'" placement="top">
              <el-tag v-if="row.risk === 'high'" type="danger" size="small">数据缩水</el-tag>
              <el-tag v-else-if="!row.rows" type="info" size="small">未预检</el-tag>
              <el-tag v-else type="success" size="small">正常</el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="80" fixed="right">
          <template #default="{ row }">
            <el-button type="danger" link :disabled="restoring" @click="handleRestore(row)">恢复</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="!snapshotLoading && activeFiles.length === 0" style="text-align:center;color:#999;padding:16px">
        该日期没有快照文件（可能已被清理），请点左上角「返回日期列表」重新选择
      </div>
      <div class="snapshot-note">
        提示：优先选「清空前」来源的快照 —— 误清后它是唯一能还原完整数据的一份。
        确认码有效期 {{ planExpireSeconds / 60 }} 分钟且仅可使用一次；恢复成功后本页会自动刷新。
      </div>
    </template>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, computed } from 'vue'
import { ElMessageBox } from 'element-plus'
import { RefreshLeft, Refresh, Clock, MagicStick, Delete } from '@element-plus/icons-vue'
import { useSnapshotRestore } from '@/composables/useSnapshotRestore'

const props = defineProps<{
  ensurePasswordVerified: () => Promise<boolean>
  planExpireSeconds: number
  loadDbConfig: () => Promise<void>
}>()

const emit = defineEmits<{
  (e: 'update:planExpireSeconds', value: number): void
}>()

const planExpireSecondsLocal = computed({
  get: () => props.planExpireSeconds,
  set: (v) => emit('update:planExpireSeconds', v)
})

const {
  precheckCols,
  snapshotRows,
  snapshotLoading,
  restoring,
  snapshotNote,
  activeDate,
  snapshotDates,
  activeFiles,
  activeSizeMB,
  activeHighRisk,
  openDate,
  closeDate,
  snapshotTableRef,
  selectedRows,
  tidying,
  selectedMB,
  selectedFullCount,
  handleSelectionChange,
  isRowSelectable,
  clearSelection,
  selectTidyCandidates,
  handleTidy,
  currentText,
  precheckText,
  precheckStyle,
  snapshotRowClass,
  kindLabel,
  kindTagType,
  loadSnapshots,
  handleRestore
} = useSnapshotRestore({
  ensurePasswordVerified: props.ensurePasswordVerified,
  planExpireSeconds: planExpireSecondsLocal,
  loadDbConfig: props.loadDbConfig
})

onMounted(() => {
  loadSnapshots()
})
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

/* ---------- 从快照恢复区块 ---------- */
.snapshot-subtitle {
  margin: 4px 0 10px;
  font-size: var(--font-size-base);
  font-weight: 600;
  color: var(--text-primary);
}

.snapshot-steps {
  margin: 0 0 12px;
  padding-left: 20px;
  color: var(--text-regular);
  font-size: var(--font-size-sm);
  line-height: 1.9;
}

.snapshot-steps li {
  margin: 2px 0;
}

.snapshot-notes {
  margin: 0;
  padding-left: 20px;
  color: var(--text-regular);
  font-size: var(--font-size-sm);
  line-height: 1.9;
}

.precheck-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.precheck-cell > span:first-child {
  font-size: 13px;
  font-weight: 600;
}

.precheck-cur {
  font-size: 11px;
  color: #909399;
}

/* 高风险行：整行淡红底，配合「数据缩水」红标签一眼可辨 */
:deep(.snapshot-risk-row) {
  background-color: rgba(245, 108, 108, 0.08) !important;
}

:deep(.snapshot-risk-row:hover > td) {
  background-color: rgba(245, 108, 108, 0.14) !important;
}

.snapshot-note {
  margin-top: 10px;
  padding: 8px 12px;
  border-radius: var(--border-radius-md);
  background-color: rgba(245, 108, 108, 0.08);
  border: 1px solid rgba(245, 108, 108, 0.25);
  color: var(--danger-color);
  font-size: var(--font-size-sm);
  line-height: 1.7;
}

/* ---------- v1.8.27 快照日期索引 / 二级页 ---------- */
.snapshot-section-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 18px 0 10px;
  font-size: var(--font-size-base);
  font-weight: 600;
  color: var(--text-primary);
}

.snapshot-detail-header {
  padding: 10px 14px;
  margin-bottom: 12px;
  border-radius: var(--border-radius-md);
  background-color: var(--bg-page, #f5f7fa);
  border: 1px solid var(--border-light, #e4e7ed);
}

.snapshot-detail-title {
  font-size: var(--font-size-lg);
  font-weight: 600;
  color: var(--text-primary);
}

.snapshot-detail-meta {
  margin-left: 10px;
  font-size: var(--font-size-sm);
  color: #909399;
}

.snapshot-detail-warn {
  color: var(--danger-color);
}

/* ---------- v1.8.28 快照整理 ---------- */
.snapshot-tidy-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-sm);
  padding: 8px 12px;
  margin-bottom: 8px;
  border-radius: var(--border-radius-md);
  background-color: var(--bg-secondary, #fafafa);
  border: 1px solid var(--border-light, #e4e7ed);
}

.snapshot-tidy-left {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  flex-wrap: wrap;
}

.snapshot-tidy-info {
  font-size: var(--font-size-sm);
  color: var(--text-regular);
}

.snapshot-tidy-info b {
  color: var(--primary-color);
}

.snapshot-tidy-warn {
  color: var(--danger-color);
  font-weight: 600;
}

.snapshot-tidy-hint {
  margin-bottom: 10px;
  font-size: 12px;
  line-height: 1.7;
  color: #909399;
}
</style>
