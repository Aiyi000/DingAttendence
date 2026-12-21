<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
const now = new Date()
const year = ref(now.getFullYear())
const month = ref(now.getMonth() + 1)
const groups = ref([])
const groupId = ref('all')
const rows = ref([])
const hours = ref([])
const detail = ref(null)
// 汇总优先视图：默认每人一行汇总，点展开看逐日；只看异常开关；完整宽表默认收起
const onlyAbnormal = ref(false)
const showFullDetail = ref(false)
const summaryRows = computed(() => {
  if (!detail.value) return []
  const list = detail.value.employees || []
  return onlyAbnormal.value ? list.filter(r => (r.abnormalCount || 0) > 0) : list
})
const weekNames = ['日', '一', '二', '三', '四', '五', '六']
const weekday = d => weekNames[new Date(d + 'T00:00:00').getDay()]
const calendar = ref({})  // 节假日历例外日期：date -> {dayType, name, statutory}
const isWeekendDay = d => { const w = new Date(d + 'T00:00:00').getDay(); return w === 0 || w === 6 }
/** 休息日判定与后端一致：放假日/公司假休、调休上班日不休、其余看周末。 */
const isRestDay = d => {
  const ex = calendar.value[d]
  if (ex) return ex.dayType !== 'ADJUSTED_WORKDAY'
  return isWeekendDay(d)
}
const calName = d => {
  const ex = calendar.value[d]
  return ex ? (ex.dayType === 'ADJUSTED_WORKDAY' ? '调休上班' : ex.name) : ''
}
async function load() {
  try {
    rows.value = await api(`/api/reports/monthly?year=${year.value}&month=${month.value}`)
    hours.value = await api(`/api/reports/monthly/employee-hours?year=${year.value}&month=${month.value}`)
    detail.value = await api(`/api/reports/monthly-detail?groupId=${encodeURIComponent(groupId.value)}&year=${year.value}&month=${month.value}`)
    calendar.value = await api(`/api/work-calendar?year=${year.value}&month=${month.value}`).catch(() => ({}))
    ElMessage.success(`已生成 ${year.value} 年 ${month.value} 月报表：${detail.value.employees.length} 人 × ${detail.value.days.length} 天`)
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
}
async function loadGroups() {
  groups.value = await api('/api/employees/groups')
  // 部门负责人只能看本部门：默认选第一个组（后端也会按本部门过滤）
  if (store.isDeptManager && groups.value.length) groupId.value = groups.value[0].groupId
}
/** 逐日明细 el-table：按列 prop（day:YYYY-MM-DD）找到对应格子，返回底色类名。 */
function detailCellClass({ row, column }) {
  if (!column.property?.startsWith('day:')) return ''
  const date = column.property.slice(4)
  const cell = row.cells?.find(c => c.date === date)
  if (!cell) return ''
  if (cell.mismatch) return 'cell-mismatch'
  if (cell.status === 'NORMAL' && cell.reason?.startsWith('请假')) return 'cell-leave'
  if (isRestDay(date)) return 'cell-weekend'
  return ''
}
function cellOf(row, column) {
  const date = column.property.slice(4)
  return row.cells?.find(c => c.date === date)
}
/** 汇总展开后的紧凑日格底色类名。 */
function dayCellClass(cell) {
  if (!cell) return 'day-empty'
  if (cell.mismatch) return 'day-bad'
  if (cell.status === 'NORMAL' && cell.reason?.startsWith('请假')) return 'day-leave'
  if (cell.status === 'PENDING') return 'day-pending'
  if (isRestDay(cell.date)) return 'day-weekend'
  return ''
}
/** 紧凑日格悬停提示：打卡时间、工时与原因。 */
function dayTitle(cell) {
  if (!cell) return ''
  const parts = [cell.date + ' 周' + weekday(cell.date) + (calName(cell.date) ? '（' + calName(cell.date) + '）' : ''), '班次：' + (cell.shiftName || '休')]
  if (cell.shiftName && cell.shiftName !== '休') {
    parts.push('打卡：' + (cell.checkIn ? cell.checkIn.slice(0, 5) : '--:--') + '–' + (cell.checkOut ? cell.checkOut.slice(0, 5) : '--:--'))
    parts.push('工时：' + cell.actualHours + ' 小时（排班 ' + cell.scheduledHours + ' 小时）')
    if (cell.segments?.length > 1) {
      for (const s of cell.segments) {
        parts.push(s.label + ' ' + (s.actualIn ? s.actualIn.slice(0, 5) : '--:--') + '–' + (s.actualOut ? s.actualOut.slice(0, 5) : '--:--') + (s.normal ? '' : '（' + s.reason + '）'))
      }
    }
  }
  if (cell.reason) parts.push(cell.reason)
  return parts.join('\n')
}
onMounted(async () => { await loadGroups(); await load() })
</script>
<template>
  <div class="card">
    <h2>月度报表</h2>
    <div class="row">
      <label>部门（考勤组）
        <el-select v-model="groupId" @change="load" style="width: 220px">
          <el-option v-if="!store.isDeptManager" value="all" label="全部员工" />
          <el-option v-for="g in groups" :key="g.groupId" :value="g.groupId" :label="`${g.name}（${g.employeeCount} 人）`" />
        </el-select>
      </label>
      <span v-if="store.isDeptManager" class="msg">当前账号仅可查看本部门（{{ store.managedDept }}）的报表</span>
      <label>年份<el-input-number v-model="year" :controls="false" style="width: 100px" /></label>
      <label>月份<el-input-number v-model="month" :min="1" :max="12" :controls="false" style="width: 80px" /></label>
      <el-button type="primary" @click="load">生成报表</el-button>
    </div>
    <h3>各部门汇总（{{ year }} 年 {{ month }} 月）</h3>
    <el-table :data="rows" stripe style="width: 100%">
      <el-table-column prop="deptName" label="部门" />
      <el-table-column prop="employeeCount" label="人数" />
      <el-table-column prop="scheduledHours" label="排班小时" />
      <el-table-column prop="actualHours" label="实际工时" />
      <el-table-column prop="normalCount" label="正常人次" />
      <el-table-column prop="abnormalCount" label="异常人次" />
      <el-table-column prop="leaveHours" label="请假小时" />
      <el-table-column label="加班转工时（小时）">
        <template #default="{ row }">{{ row.convertedWorkHours ?? 0 }}</template>
      </el-table-column>
      <el-table-column prop="remainingAnnualLeaveHours" label="剩余年假（小时）" />
    </el-table>
    <h3>员工工时（排班 vs 实际）</h3>
    <el-table :data="hours" stripe style="width: 100%">
      <el-table-column prop="name" label="姓名" />
      <el-table-column prop="deptName" label="部门" />
      <el-table-column prop="scheduledHours" label="排班小时" />
      <el-table-column prop="actualHours" label="实际工时" />
      <el-table-column label="加班转工时（小时）">
        <template #default="{ row }">{{ row.convertedWorkHours ?? 0 }}</template>
      </el-table-column>
    </el-table>
  </div>

  <div class="card" v-if="detail">
    <h3>逐日明细：{{ groupId === 'all' ? '全部员工' : (groups.find(g => g.groupId === groupId)?.name || groupId) }}（{{ year }} 年 {{ month }} 月）</h3>
    <p>默认每人一行汇总，点左侧箭头展开看逐日；<span class="bad">红色格子</span>表示打卡与排班对不上（迟到 / 早退 / 缺勤 / 未打卡，容忍 15 分钟），鼠标悬停可看打卡时间与原因。夜班按次日下班时间核对。</p>
    <div class="row">
      <el-switch v-model="onlyAbnormal" active-text="只看异常" />
      <el-button size="small" @click="showFullDetail = !showFullDetail">{{ showFullDetail ? '收起完整明细表' : '显示完整明细表' }}</el-button>
      <span class="msg">共 {{ detail.employees.length }} 人<span v-if="onlyAbnormal">，异常 {{ summaryRows.length }} 人</span></span>
    </div>
    <el-table :data="summaryRows" stripe style="width: 100%" row-key="employeeId">
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="day-grid">
            <div v-for="cell in row.cells" :key="cell.date" class="day-cell" :class="dayCellClass(cell)" :title="dayTitle(cell)">
              <div class="day-num">{{ cell.date.slice(8) }}<small> {{ weekday(cell.date) }}</small></div>
              <div class="day-shift">{{ cell.shiftName }}</div>
              <div v-if="cell.shiftName !== '休'" class="day-hours">{{ cell.actualHours }}h</div>
              <div v-else class="day-hours">—</div>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="员工" width="130" fixed="left">
        <template #default="{ row }"><b>{{ row.name }}</b><br /><small>{{ row.deptName }}</small></template>
      </el-table-column>
      <el-table-column prop="totalScheduledHours" label="排班小时" width="90" align="center" />
      <el-table-column prop="totalActualHours" label="实际工时" width="90" align="center" />
      <el-table-column label="迟到" width="70" align="center">
        <template #default="{ row }"><span :class="row.lateCount ? 'bad' : ''">{{ row.lateCount || 0 }}</span></template>
      </el-table-column>
      <el-table-column label="早退" width="70" align="center">
        <template #default="{ row }"><span :class="row.earlyCount ? 'bad' : ''">{{ row.earlyCount || 0 }}</span></template>
      </el-table-column>
      <el-table-column label="缺勤" width="70" align="center">
        <template #default="{ row }"><span :class="row.absentCount ? 'bad' : ''">{{ row.absentCount || 0 }}</span></template>
      </el-table-column>
      <el-table-column prop="abnormalCount" label="异常" width="70" align="center">
        <template #default="{ row }"><span :class="row.abnormalCount ? 'bad' : ''">{{ row.abnormalCount }}</span></template>
      </el-table-column>
      <el-table-column prop="leaveHours" label="请假小时" width="90" align="center" />
      <el-table-column label="剩余年假（小时）" width="120" align="center">
        <template #default="{ row }">{{ row.remainingAnnualLeaveHours ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="正常" width="70" align="center">
        <template #default="{ row }">{{ row.normalCount }}</template>
      </el-table-column>
    </el-table>
    <p v-if="!summaryRows.length">没有符合条件的人员。</p>

    <div v-if="showFullDetail" style="margin-top: 16px">
      <h3>完整逐日明细表</h3>
      <p>每格显示班次简称、上下班打卡时间与当天工时；<span class="bad">红色格子</span>表示打卡与排班对不上，鼠标悬停可看原因。</p>
      <el-table :data="detail.employees" stripe style="width: 100%" max-height="560" :cell-class-name="detailCellClass" row-key="employeeId">
        <el-table-column label="员工" width="110" fixed="left">
          <template #default="{ row }"><b>{{ row.name }}</b><br /><small>{{ row.deptName }}</small></template>
        </el-table-column>
        <el-table-column v-for="d in detail.days" :key="d" :prop="'day:' + d" width="96" align="center" :class-name="isRestDay(d) ? 'col-weekend' : ''">
          <template #header>{{ d.slice(8) }}<br /><small>{{ weekday(d) }}</small><br v-if="calName(d)" /><small v-if="calName(d)" style="color:#b45309">{{ calName(d) }}</small></template>
          <template #default="{ row, column }">
            <div v-if="cellOf(row, column)" :title="cellOf(row, column).reason || (cellOf(row, column).shiftName === '休' ? '休息' : '正常出勤')">
              <div class="cell-shift">{{ cellOf(row, column).shiftName }}</div>
              <div v-if="cellOf(row, column).shiftName !== '休'" class="cell-time">
                {{ cellOf(row, column).checkIn ? cellOf(row, column).checkIn.slice(0, 5) : '--:--' }}–{{ cellOf(row, column).checkOut ? cellOf(row, column).checkOut.slice(0, 5) : '--:--' }}
              </div>
              <div v-if="cellOf(row, column).segments?.length > 1" class="cell-segs">
                <div v-for="s in cellOf(row, column).segments" :key="s.label" :class="s.normal ? '' : 'seg-bad'">
                  {{ s.label }} {{ s.actualIn ? s.actualIn.slice(0, 5) : '--:--' }}–{{ s.actualOut ? s.actualOut.slice(0, 5) : '--:--' }}
                </div>
              </div>
              <div v-if="cellOf(row, column).shiftName !== '休'" class="cell-hours">{{ cellOf(row, column).actualHours }} 小时</div>
              <div v-if="cellOf(row, column).mismatch" class="cell-reason">{{ cellOf(row, column).reason }}</div>
              <div v-else-if="cellOf(row, column).reason?.startsWith('请假')" class="cell-reason leave-text">{{ cellOf(row, column).reason }}</div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="合计" width="120" fixed="right" align="center">
          <template #header>合计<br /><small>排班/实际</small></template>
          <template #default="{ row }">{{ row.totalScheduledHours }} / {{ row.totalActualHours }}<br /><small>正常 {{ row.normalCount }} · 异常 {{ row.abnormalCount }}</small></template>
        </el-table-column>
      </el-table>
    </div>
    <p v-if="!detail.employees.length">该部门暂无员工，请先到“人员管理”同步或生成演示数据。</p>
  </div>
</template>
<style scoped>
.cell-shift { font-weight: 700; }
.cell-time { white-space: nowrap; }
.cell-segs { font-size: 11px; white-space: nowrap; color: #4b5563; }
.cell-segs .seg-bad { color: #b91c1c; font-weight: 700; }
.cell-hours { color: #6b7280; }
.cell-reason { font-size: 11px; font-weight: 700; white-space: normal; }
.cell-reason.leave-text { color: #2563eb; font-weight: 400; }
.bad { color: #dc2626; font-weight: 700; }
/* 汇总展开的紧凑日格：一行 7 格（按周排），只显示日期、班次简称与工时，详情放悬停提示 */
.day-grid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 6px; padding: 4px 0; }
.day-cell { border: 1px solid #e5e7eb; border-radius: 6px; padding: 4px 6px; background: #fff; min-width: 0; }
.day-cell.day-bad { background: #fee2e2; border-color: #fca5a5; color: #b91c1c; }
.day-cell.day-leave { background: #eff6ff; }
.day-cell.day-weekend { background: #f9fafb; }
.day-cell.day-pending { background: #f9fafb; color: #9ca3af; }
.day-num { font-size: 12px; color: #6b7280; }
.day-num small { color: #9ca3af; }
.day-shift { font-weight: 700; font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.day-hours { font-size: 12px; color: #6b7280; }
.day-cell.day-bad .day-hours { color: #b91c1c; }
</style>
<style>
/* 逐日明细格子底色（el-table 单元格类名需用非 scoped 样式覆盖） */
.el-table .cell-mismatch { background: #fee2e2 !important; color: #b91c1c; }
.el-table .cell-leave { background: #eff6ff !important; }
.el-table .cell-weekend { background: #f9fafb; }
.el-table .col-weekend { background: #f9fafb; }
</style>
