<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'

/** 模块可选值（后端约定）。 */
const modules = ['登录', '排班', '班次', '审批', '假期余额', '权限管理', '人员', '钉钉同步', '系统']
const roleLabel = r => ({ ADMIN: '管理员', HR: '人事', DEPT_MANAGER: '部门负责人' }[r] || r || '—')
const roleTagType = r => ({ ADMIN: 'danger', HR: '', DEPT_MANAGER: 'warning' }[r] || 'info')

/** 排班变更日志的 detail 格式：摘要 + '\n@@SCHEDULE_DIFF@@\n' + JSON
 *（见后端 ScheduleChangeLog）。有 diff 的行可展开看逐格明细。 */
const DIFF_MARKER = '\n@@SCHEDULE_DIFF@@\n'
function parseDiff(detail) {
  if (!detail || !detail.includes(DIFF_MARKER)) return null
  const idx = detail.indexOf(DIFF_MARKER)
  try {
    return { summary: detail.slice(0, idx), data: JSON.parse(detail.slice(idx + DIFF_MARKER.length)) }
  } catch { return { summary: detail.slice(0, idx), data: null } }
}
const summaryOf = row => parseDiff(row.detail)?.summary || row.detail || ''
const diffOf = row => parseDiff(row.detail)?.data || null
const hasDiff = row => !!diffOf(row) && Array.isArray(diffOf(row).changes)

const filters = reactive({ operator: '', module: '', range: [] })
const list = ref({ records: [], total: 0, page: 1, size: 20 })
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ page: String(list.value.page), size: String(list.value.size) })
    if (filters.operator.trim()) q.set('operatorId', filters.operator.trim())
    if (filters.module) q.set('module', filters.module)
    if (filters.range?.length === 2) { q.set('start', filters.range[0]); q.set('end', filters.range[1]) }
    const r = await api(`/api/logs?${q.toString()}`)
    list.value.records = r.records || []
    list.value.total = r.total || 0
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}
function search() { list.value.page = 1; load() }
function reset() {
  filters.operator = ''
  filters.module = ''
  filters.range = []
  search()
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>操作日志</h2>
    <p>记录登录、排班、班次、审批等关键操作。仅管理员与人事可见（部门负责人不可查看本页，后端返回 403）。排班变更日志带逐格明细：点行左侧箭头展开，可看每位员工每天的“旧班次 → 新班次”。</p>
    <div class="row">
      <el-input v-model="filters.operator" placeholder="操作人（用户名或 ID）" clearable style="width: 200px" />
      <el-select v-model="filters.module" placeholder="模块" clearable style="width: 150px">
        <el-option v-for="m in modules" :key="m" :value="m" :label="m" />
      </el-select>
      <el-date-picker v-model="filters.range" type="daterange" range-separator="至"
        start-placeholder="开始日期" end-placeholder="结束日期" value-format="YYYY-MM-DD" />
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="reset">重置</el-button>
    </div>
    <el-table :data="list.records" stripe style="width: 100%" v-loading="loading" :row-key="row => row.id">
      <el-table-column type="expand" width="40">
        <template #default="{ row }">
          <div v-if="hasDiff(row)" style="padding: 4px 12px 12px">
            <p style="margin: 4px 0">
              <b>{{ diffOf(row).operation }}：{{ diffOf(row).scope || '' }}，共 {{ diffOf(row).total }} 处变更</b>
            </p>
            <p v-if="diffOf(row).operations?.length" style="margin: 4px 0; color: #6b7280">
              操作方式：
              <el-tag v-for="(op, i) in diffOf(row).operations" :key="i" size="small" style="margin-right: 6px">{{ op.label || op.type }}</el-tag>
            </p>
            <el-table :data="diffOf(row).changes" stripe size="small" style="width: 100%">
              <el-table-column prop="employeeName" label="员工" width="100" />
              <el-table-column prop="department" label="部门" width="100" />
              <el-table-column prop="date" label="日期" width="120" />
              <el-table-column label="旧班次" width="110">
                <template #default="{ row: c }"><el-tag :type="c.oldShift === '休' ? 'info' : ''">{{ c.oldShift }}</el-tag></template>
              </el-table-column>
              <el-table-column width="40" align="center"><template #default>→</template></el-table-column>
              <el-table-column label="新班次" width="110">
                <template #default="{ row: c }"><el-tag :type="c.newShift === '休' ? 'info' : 'success'">{{ c.newShift }}</el-tag></template>
              </el-table-column>
            </el-table>
          </div>
          <div v-else style="padding: 4px 12px; color: #6b7280; white-space: pre-wrap">{{ row.detail || '—' }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="时间" width="175" />
      <el-table-column label="操作人" width="110">
        <template #default="{ row }">{{ row.operatorName || row.operatorId }}</template>
      </el-table-column>
      <el-table-column label="角色" width="110">
        <template #default="{ row }"><el-tag :type="roleTagType(row.operatorRole)">{{ roleLabel(row.operatorRole) }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="module" label="模块" width="100" />
      <el-table-column prop="action" label="操作" width="130" />
      <el-table-column label="目标" width="150">
        <template #default="{ row }">{{ row.targetType ? `${row.targetType}${row.targetId ? ' #' + row.targetId : ''}` : '—' }}</template>
      </el-table-column>
      <el-table-column label="详情" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          {{ summaryOf(row) }}
          <el-tag v-if="hasDiff(row)" size="small" type="info" style="margin-left: 6px">可展开 {{ diffOf(row).total }} 处变更</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="department" label="部门" width="100" />
      <el-table-column prop="ipAddress" label="IP" width="130" />
    </el-table>
    <p v-if="!list.records.length && !loading">暂无操作日志。</p>
    <el-pagination
      :current-page="list.page" :page-size="list.size" :total="list.total"
      layout="total, sizes, prev, pager, next, jumper" :page-sizes="[10, 20, 50]"
      style="margin-top: 12px"
      @current-change="p => { list.page = p; load() }"
      @size-change="s => { list.size = s; list.page = 1; load() }" />
  </div>
</template>
