<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'

const statusFilter = ref('PENDING')
const rows = ref([])
const loading = ref(false)
const isPending = r => (r.status || '').toUpperCase() === 'PENDING'
const statusLabel = r => isPending(r) ? '待处理' : '已处理'
const statusType = r => isPending(r) ? 'warning' : 'success'
const subTypeLabel = s => ({ WEEKDAY: '工作日加班', WEEKEND: '周末加班', HOLIDAY: '节假日加班' }[s] || s || '—')
const modeLabel = m => ({ COMP_OFF: '全部转调休', WORK_HOURS: '全部转工时', SPLIT: '拆分' }[m] || m || '—')
/** 转换结果文案：拆分时两段都写，未拆分只写对应的一段。 */
function resultText(r) {
  if (isPending(r)) return '—'
  const parts = []
  if (r.compOffHours != null && Number(r.compOffHours) > 0) parts.push(`${r.compOffHours} 小时转调休`)
  if (r.workHours != null && Number(r.workHours) > 0) parts.push(`${r.workHours} 小时转工时`)
  if (!parts.length) return modeLabel(r.mode)
  return parts.join(' + ')
}
async function load() {
  loading.value = true
  try {
    const q = statusFilter.value === 'ALL' ? '' : `?status=${statusFilter.value}`
    rows.value = await api(`/api/overtime-conversions${q}`) || []
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}

/* ---------- 处理弹窗 ---------- */
const dialogVisible = ref(false)
const current = ref(null)
const decide = ref({ mode: 'COMP_OFF', compOffHours: 0, workHours: 0 })
function openDecide(r) {
  current.value = r
  decide.value = { mode: 'COMP_OFF', compOffHours: Number(r.overtimeHours) || 0, workHours: 0 }
  dialogVisible.value = true
}
function onModeChange() {
  const total = Number(current.value?.overtimeHours) || 0
  if (decide.value.mode === 'COMP_OFF') { decide.value.compOffHours = total; decide.value.workHours = 0 }
  if (decide.value.mode === 'WORK_HOURS') { decide.value.compOffHours = 0; decide.value.workHours = total }
}
const splitError = computed(() => {
  if (decide.value.mode !== 'SPLIT' || !current.value) return ''
  const total = Number(current.value.overtimeHours) || 0
  const sum = (Number(decide.value.compOffHours) || 0) + (Number(decide.value.workHours) || 0)
  if (Math.abs(sum - total) > 0.01) return `两段之和（${sum} 小时）必须等于加班小时（${total} 小时）`
  return ''
})
async function submitDecide() {
  if (decide.value.mode === 'SPLIT' && splitError.value) { ElMessage.warning(splitError.value); return }
  const body = {
    mode: decide.value.mode,
    compOffOvertimeHours: Number(decide.value.compOffHours) || 0,
    workOvertimeHours: Number(decide.value.workHours) || 0,
  }
  try {
    await api(`/api/overtime-conversions/${current.value.id}/decide`, { method: 'POST', body })
    ElMessage.success('已处理')
    dialogVisible.value = false
    await load()
  } catch (e) { ElMessage.error('处理失败：' + e.message) }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>加班转换处理</h2>
    <p>加班审批通过后，按考勤组策略为“人工选择”的记录出现在这里，由人事或该员工所在部门负责人处理：全部转调休、全部转工时，或拆分到两边。转调休的小时计入员工调休假余额，转工时的小时计入月度实际工时统计。</p>
    <div class="row">
      <el-radio-group v-model="statusFilter" @change="load">
        <el-radio-button value="PENDING">待处理</el-radio-button>
        <el-radio-button value="DECIDED">已处理</el-radio-button>
        <el-radio-button value="ALL">全部</el-radio-button>
      </el-radio-group>
      <el-button @click="load" :loading="loading">刷新</el-button>
    </div>
    <el-table :data="rows" stripe style="width: 100%" v-loading="loading">
      <el-table-column prop="employeeName" label="申请人" width="110" />
      <el-table-column prop="deptName" label="部门" width="110" />
      <el-table-column prop="overtimeDate" label="加班日期" width="130" />
      <el-table-column prop="overtimeHours" label="加班小时" width="90" />
      <el-table-column label="子类型" width="120">
        <template #default="{ row }">{{ subTypeLabel(row.subType) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }"><el-tag :type="statusType(row)" size="small">{{ statusLabel(row) }}</el-tag></template>
      </el-table-column>
      <el-table-column label="转换结果" min-width="180">
        <template #default="{ row }">{{ resultText(row) }}</template>
      </el-table-column>
      <el-table-column label="处理人 / 时间" min-width="180">
        <template #default="{ row }">
          <span v-if="!isPending(row)">{{ row.decidedByName || row.decidedBy || '—' }}<span v-if="row.decidedAt">（{{ row.decidedAt }}）</span></span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button v-if="isPending(row)" size="small" type="primary" @click="openDecide(row)">处理</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!rows.length && !loading" class="muted">暂无{{ statusFilter === 'PENDING' ? '待处理' : statusFilter === 'DECIDED' ? '已处理' : '' }}的加班转换记录。</p>
  </div>

  <el-dialog v-model="dialogVisible" title="处理加班转换" width="480px">
    <template v-if="current">
      <p class="muted">{{ current.employeeName }}（{{ current.deptName }}）· {{ current.overtimeDate }} · {{ subTypeLabel(current.subType) }} · 加班 {{ current.overtimeHours }} 小时</p>
      <el-form label-width="110px">
        <el-form-item label="转换方式">
          <el-radio-group v-model="decide.mode" @change="onModeChange">
            <el-radio value="COMP_OFF">全部转调休</el-radio>
            <el-radio value="WORK_HOURS">全部转工时</el-radio>
            <el-radio value="SPLIT">拆分</el-radio>
          </el-radio-group>
        </el-form-item>
        <template v-if="decide.mode === 'SPLIT'">
          <el-form-item label="转调休（小时）">
            <el-input-number v-model="decide.compOffHours" :min="0" :max="Number(current.overtimeHours) || 0" :step="0.5" :precision="1" style="width: 100%" />
          </el-form-item>
          <el-form-item label="转工时（小时）">
            <el-input-number v-model="decide.workHours" :min="0" :max="Number(current.overtimeHours) || 0" :step="0.5" :precision="1" style="width: 100%" />
          </el-form-item>
          <p v-if="splitError" class="bad">{{ splitError }}</p>
          <p v-else class="muted">两段之和须等于加班小时（{{ current.overtimeHours }} 小时）。</p>
        </template>
        <p v-else class="muted">{{ decide.mode === 'COMP_OFF' ? `全部 ${current.overtimeHours} 小时转入调休假余额。` : `全部 ${current.overtimeHours} 小时计入月度实际工时。` }}</p>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :disabled="decide.mode === 'SPLIT' && !!splitError" @click="submitDecide">确认处理</el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
.bad { color: #dc2626; font-size: 13px; }
</style>
