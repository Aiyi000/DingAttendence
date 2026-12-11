<template>
  <view class="page">
    <view class="page-head">
      <text class="page-title">部门排班</text>
      <text class="page-sub">{{ deptName }} · {{ monthLabel(month) }}（简化版：批量排班 + 查看）</text>
    </view>

    <view class="filter-bar">
      <picker mode="selector" :range="monthLabels" :value="monthIdx" @change="onMonthSelect" class="filter-picker">
        <view class="filter-box">{{ monthLabel(month) }} ▾</view>
      </picker>
    </view>

    <view v-if="loading && employees.length === 0" class="loading-box">
      <view class="spinner"></view>
      <text class="muted">加载中…</text>
    </view>

    <view v-else-if="!canManage" class="card empty-state">
      <text class="empty-title">仅部门负责人可用</text>
      <text class="empty-sub">移动端排班只开放给部门负责人（与管理员），普通员工请在 PC 端查看自己的排班</text>
    </view>

    <template v-else-if="employees.length === 0">
      <view class="card empty-state">
        <text class="empty-title">本部门暂无员工</text>
        <text class="empty-sub">请先在 PC 端维护好本部门的员工档案</text>
      </view>
    </template>

    <template v-else>
      <!-- 批量排班：三种任务式操作，与 PC 端 Scheduling.vue 的 BULK_MODES 对应 -->
      <view class="card">
        <text class="field-label">批量排班</text>
        <view class="seg">
          <view v-for="(m, i) in BULK_MODES" :key="m.id" class="seg-item" :class="{ active: bulkModeIdx === i }" @click="bulkModeIdx = i">
            <text class="seg-text" :class="{ active: bulkModeIdx === i }">{{ m.label }}</text>
          </view>
        </view>
        <text class="muted">{{ BULK_MODES[bulkModeIdx].hint }}</text>

        <!-- 按员工：一位员工、一段日期、一个班次 -->
        <template v-if="bulkMode === 'employee'">
          <text class="field-label">员工</text>
          <picker :value="bulkEmpIdx" :range="empLabels" @change="onBulkEmpChange">
            <view class="picker-box">{{ empLabels[bulkEmpIdx] || '请选择员工' }} ▾</view>
          </picker>
          <text class="field-label">班次</text>
          <picker :value="bulkShiftIdx" :range="shiftLabels" @change="onBulkShiftChange">
            <view class="picker-box">{{ shiftLabels[bulkShiftIdx] || '请选择班次' }} ▾</view>
          </picker>
          <text class="field-label">开始日期</text>
          <picker mode="date" :value="bulkStart" @change="onBulkStartChange">
            <view class="picker-box">{{ bulkStart }} ▾</view>
          </picker>
          <text class="field-label">结束日期</text>
          <picker mode="date" :value="bulkEnd" @change="onBulkEndChange">
            <view class="picker-box">{{ bulkEnd }} ▾</view>
          </picker>
          <view class="switch-row">
            <text class="switch-label">跳过周末</text>
            <switch :checked="skipWeekend" @change="onSkipWeekendChange" />
          </view>
          <button class="primary-btn block-btn" @click="applyRowFill">应用到这些日期</button>
        </template>

        <!-- 按日期：全部门同一天、一个班次 -->
        <template v-if="bulkMode === 'date'">
          <text class="field-label">日期</text>
          <picker mode="date" :value="bulkDate" @change="onBulkDateChange">
            <view class="picker-box">{{ bulkDate }} ▾</view>
          </picker>
          <text class="field-label">班次</text>
          <picker :value="bulkShiftIdx" :range="shiftLabels" @change="onBulkShiftChange">
            <view class="picker-box">{{ shiftLabels[bulkShiftIdx] || '请选择班次' }} ▾</view>
          </picker>
          <button class="primary-btn block-btn" @click="applyColumnFill">应用到全部门这一天</button>
        </template>

        <!-- 复制上周：按员工复制上周同一天的班次，休息也会覆盖 -->
        <template v-if="bulkMode === 'week'">
          <text class="field-label">目标周的周一</text>
          <picker mode="date" :value="bulkMonday" @change="onBulkMondayChange">
            <view class="picker-box">{{ bulkMonday }} ▾</view>
          </picker>
          <button class="primary-btn block-btn" @click="applyCopyWeek">复制上周到这一周</button>
        </template>
      </view>

      <!-- 查看：每人一张迷你月历，点格子看当天班次详情 -->
      <view v-for="e in employees" :key="e.id" class="card emp-card">
        <view class="row">
          <text class="emp-name">{{ e.name }}</text>
          <text class="muted">已排 {{ scheduledCount(e.id) }} 天</text>
        </view>
        <view class="week-head">
          <text v-for="w in ['一', '二', '三', '四', '五', '六', '日']" :key="w" class="week-cell">{{ w }}</text>
        </view>
        <view class="mini-grid">
          <view v-for="i in leadingBlanks" :key="'b' + i" class="mini-cell blank"></view>
          <view v-for="d in days" :key="d" class="mini-cell" :class="{ on: grid[e.id] && grid[e.id][d] }"
            :style="grid[e.id] && grid[e.id][d] ? 'background:' + shiftColor(grid[e.id][d]) : ''"
            @click="showCellDetail(e, d)">
            <text class="mini-day" :class="{ on: grid[e.id] && grid[e.id][d] }">{{ dayNum(d) }}</text>
          </view>
        </view>
      </view>

      <view class="bottom-spacer"></view>
      <view class="bottom-bar">
        <button class="primary-btn flex1" :disabled="!dirty || saving" :loading="saving" @click="save">保存本月排班{{ dirty ? `（${changeCount} 处变更）` : '' }}</button>
      </view>
    </template>
  </view>
</template>

<script setup>
import { ref, computed } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { api, getUser, today } from '../../utils/api.js'
import { MONTH_OPTIONS, monthLabel } from '../../utils/labels.js'

// 与 PC 端 Scheduling.vue 的 BULK_MODES 对应（移动端简化版只做这三种 + 查看，
// 不做拖拽框选；批量结果先改本地表，点底部“保存本月排班”才一次性发给后端）。
const BULK_MODES = [
  { id: 'employee', label: '按员工', operation: 'ROW_FILL', hint: '为一位员工的连续日期设置班次，可跳过周末。' },
  { id: 'date', label: '按日期', operation: 'COLUMN_FILL', hint: '为全部门在指定日期统一设置班次。' },
  { id: 'week', label: '复制上周', operation: 'COPY_PREV_WEEK', hint: '按员工复制上周同一天的班次，休息也会覆盖到目标周。' },
]

const user = ref(getUser())
const canManage = computed(() => ['DEPT_MANAGER', 'ADMIN'].includes(user.value?.role))
const deptName = computed(() => user.value?.department || '全部部门')

// 月份下拉：复用年月筛选的选项，但排班必须落在具体月份，去掉“全部月份”
const scheduleMonths = MONTH_OPTIONS.filter((o) => o.value)
const month = ref(scheduleMonths[0]?.value || today().slice(0, 7))
const monthLabels = scheduleMonths.map((o) => o.label)
const monthIdx = computed(() => Math.max(0, scheduleMonths.findIndex((o) => o.value === month.value)))

const loading = ref(false)
const saving = ref(false)
const employees = ref([])
const days = ref([])
const shifts = ref([])
const grid = ref({})       // 本地表：empId -> { date: shiftId }（只存已排班的格子，休息不存，与 PC 端一致）
const original = ref({})   // 加载时的表，用于算变更数
const operations = ref([])  // 本次批量操作记录，随保存发给后端写进排班日志

const bulkModeIdx = ref(0)
const bulkMode = computed(() => BULK_MODES[bulkModeIdx.value].id)
const bulkEmpIdx = ref(0)
const bulkShiftIdx = ref(0)
const bulkStart = ref('')
const bulkEnd = ref('')
const skipWeekend = ref(true)
const bulkDate = ref('')
const bulkMonday = ref('')

const empLabels = computed(() => employees.value.map((e) => e.name + (e.deptName ? `（${e.deptName}）` : '')))
const shiftOptions = computed(() => [{ value: null, label: '休息' }, ...shifts.value.map((s) => ({ value: s.id, label: s.name }))])
const shiftLabels = computed(() => shiftOptions.value.map((o) => o.label))
const shiftById = computed(() => {
  const m = {}
  for (const s of shifts.value) m[s.id] = s
  return m
})
const leadingBlanks = computed(() => {
  if (!days.value.length) return 0
  const wd = new Date(`${days.value[0]}T00:00:00`).getDay()
  return (wd + 6) % 7 // 周一为首列
})

const changeCount = computed(() => {
  let n = 0
  for (const e of employees.value) {
    const a = grid.value[e.id] || {}
    const b = original.value[e.id] || {}
    const dates = new Set([...Object.keys(a), ...Object.keys(b)])
    for (const d of dates) if ((a[d] ?? null) !== (b[d] ?? null)) n++
  }
  return n
})
const dirty = computed(() => changeCount.value > 0)

onLoad(() => { if (canManage.value) loadGrid() })

async function loadGrid() {
  loading.value = true
  try {
    // 与 PC 端 Scheduling.vue 一致：GET /api/schedules/grid?groupId=all&year&month；
    // 部门负责人由后端 permission.deptScope() 自动限定到本部门。
    const [y, m] = month.value.split('-').map(Number)
    const data = await api(`/api/schedules/grid?groupId=all&year=${y}&month=${m}`)
    days.value = data.days || []
    employees.value = data.employees || []
    shifts.value = data.shifts || []
    const g = {}
    for (const e of employees.value) g[e.id] = {}
    for (const [empId, cells] of Object.entries(data.cells || {})) {
      if (!g[empId]) g[empId] = {}
      for (const [date, shiftId] of Object.entries(cells)) {
        if (shiftId != null) g[empId][date] = shiftId
      }
    }
    grid.value = g
    original.value = JSON.parse(JSON.stringify(g))
    operations.value = []
    bulkEmpIdx.value = 0
    bulkShiftIdx.value = 0
    bulkStart.value = days.value[0] || today()
    bulkEnd.value = days.value[days.value.length - 1] || today()
    bulkDate.value = days.value[0] || today()
    bulkMonday.value = firstMonday()
  } catch (e) {
    uni.showToast({ title: '加载失败：' + e.message, icon: 'none' })
  } finally {
    loading.value = false
  }
}

function firstMonday() {
  for (const d of days.value) {
    if (new Date(`${d}T00:00:00`).getDay() === 1) return d
  }
  return days.value[0] || today()
}

function onMonthSelect(e) {
  const next = scheduleMonths[Number(e.detail.value)].value
  if (next === month.value) return
  if (dirty.value) {
    uni.showModal({
      title: '切换月份',
      content: '有未保存的修改，切换月份将丢失，确定吗？',
      success: (res) => {
        if (res.confirm) { month.value = next; loadGrid() }
      },
    })
    return
  }
  month.value = next
  loadGrid()
}

function onBulkEmpChange(e) { bulkEmpIdx.value = Number(e.detail.value) }
function onBulkShiftChange(e) { bulkShiftIdx.value = Number(e.detail.value) }
function onBulkStartChange(e) { bulkStart.value = e.detail.value }
function onBulkEndChange(e) { bulkEnd.value = e.detail.value }
function onSkipWeekendChange(e) { skipWeekend.value = e.detail.detail.value }
function onBulkDateChange(e) { bulkDate.value = e.detail.value }
function onBulkMondayChange(e) { bulkMonday.value = e.detail.value }

function setCell(empId, date, shiftId) {
  if (!grid.value[empId]) grid.value[empId] = {}
  if (shiftId == null) delete grid.value[empId][date]
  else grid.value[empId][date] = shiftId
}

function recordOp(operation, label, count) {
  operations.value.push({ operation, label, cellCount: count })
}

function applyRowFill() {
  const emp = employees.value[bulkEmpIdx.value]
  const shiftId = shiftOptions.value[bulkShiftIdx.value]?.value ?? null
  if (!emp) { uni.showToast({ title: '请先选择员工', icon: 'none' }); return }
  if (!bulkStart.value || !bulkEnd.value || bulkEnd.value < bulkStart.value) {
    uni.showToast({ title: '请检查起止日期', icon: 'none' }); return
  }
  let n = 0
  for (const d of days.value) {
    if (d < bulkStart.value || d > bulkEnd.value) continue
    if (skipWeekend.value) {
      const wd = new Date(`${d}T00:00:00`).getDay()
      if (wd === 0 || wd === 6) continue
    }
    setCell(emp.id, d, shiftId)
    n++
  }
  recordOp('ROW_FILL', `${emp.name} ${bulkStart.value} 至 ${bulkEnd.value}：${shiftOptions.value[bulkShiftIdx.value].label}${skipWeekend.value ? '（跳过周末）' : ''}`, n)
  uni.showToast({ title: `已应用 ${n} 格（未保存）`, icon: 'none' })
}

function applyColumnFill() {
  const shiftId = shiftOptions.value[bulkShiftIdx.value]?.value ?? null
  if (!days.value.includes(bulkDate.value)) {
    uni.showToast({ title: '所选日期不在本月内', icon: 'none' }); return
  }
  let n = 0
  for (const e of employees.value) { setCell(e.id, bulkDate.value, shiftId); n++ }
  recordOp('COLUMN_FILL', `${bulkDate.value} 全部门：${shiftOptions.value[bulkShiftIdx.value].label}`, n)
  uni.showToast({ title: `已应用 ${n} 格（未保存）`, icon: 'none' })
}

function applyCopyWeek() {
  const monday = bulkMonday.value
  // 与 PC 端 bulkScheduling.weekPairs 同款约束：必须是周一，且上周要完整落在本月内
  const first = days.value.indexOf(monday)
  if (first < 7 || new Date(`${monday}T00:00:00`).getDay() !== 1) {
    uni.showToast({ title: '请选择本月内、且上周也在本月内的周一', icon: 'none' }); return
  }
  let n = 0
  for (const e of employees.value) {
    for (let i = 0; i < 7; i++) {
      const to = days.value[first + i]
      const from = days.value[first + i - 7]
      setCell(e.id, to, (grid.value[e.id] || {})[from] ?? null)
      n++
    }
  }
  recordOp('COPY_PREV_WEEK', `复制上周到 ${monday} 起的一周`, n)
  uni.showToast({ title: `已应用 ${n} 格（未保存）`, icon: 'none' })
}

function scheduledCount(empId) { return Object.keys(grid.value[empId] || {}).length }
function dayNum(d) { return Number(d.slice(8)) }
function shiftColor(shiftId) { return shiftById.value[shiftId]?.color || '#0f766e' }

function showCellDetail(emp, date) {
  const shiftId = (grid.value[emp.id] || {})[date]
  const s = shiftId ? shiftById.value[shiftId] : null
  uni.showModal({
    title: `${emp.name} ${date}`,
    content: s ? `${s.name}：${(s.startTime || '').slice(0, 5)} - ${(s.endTime || '').slice(0, 5)}${s.overnight ? '（跨夜）' : ''}` : '休息',
    showCancel: false,
  })
}

async function save() {
  if (!dirty.value) return
  saving.value = true
  try {
    // 与 PC 端 Scheduling.vue 的 save() 一致：只发已排班的格子，整月原子保存；
    // operations 随保存发给后端，写进排班变更日志。
    const [y, m] = month.value.split('-').map(Number)
    const cells = []
    for (const e of employees.value) {
      for (const [date, shiftId] of Object.entries(grid.value[e.id] || {})) {
        cells.push({ employeeId: e.id, date, shiftId })
      }
    }
    const r = await api('/api/schedules/grid', {
      method: 'POST',
      body: { groupId: 'all', year: y, month: m, cells, operations: operations.value },
    })
    uni.showToast({ title: `已保存：${r.employees} 人，${r.schedules} 条排班，本次变更 ${r.changeCount ?? '?'} 处`, icon: 'none' })
    loadGrid()
  } catch (e) {
    uni.showToast({ title: '保存失败：' + e.message, icon: 'none' })
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.field-label { display: block; font-size: 28rpx; font-weight: bold; color: #111827; margin: 32rpx 0 14rpx; }
.field-label:first-child { margin-top: 0; }
/* 批量模式：横向分段选择器（与新建申请页同款） */
.seg { display: flex; background: #f1f5f9; border-radius: 16rpx; padding: 8rpx; }
.seg-item { flex: 1; height: 72rpx; display: flex; align-items: center; justify-content: center; border-radius: 12rpx; }
.seg-item.active { background: #0f766e; box-shadow: 0 4rpx 12rpx rgba(15, 118, 110, 0.25); }
.seg-text { font-size: 30rpx; color: #475569; }
.seg-text.active { color: #ffffff; font-weight: bold; }
.picker-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 22rpx 24rpx; font-size: 32rpx; text-align: center; }
.switch-row { display: flex; justify-content: space-between; align-items: center; margin: 28rpx 0 8rpx; }
.switch-label { font-size: 30rpx; color: #1f2937; }
.block-btn { width: 100%; margin-top: 28rpx; }
/* 员工迷你月历：周一为首列 */
.emp-card { display: flex; flex-direction: column; }
.emp-name { font-size: 32rpx; font-weight: bold; color: #111827; }
.week-head { display: flex; margin-top: 16rpx; }
.week-cell { width: 14.28%; text-align: center; font-size: 24rpx; color: #94a3b8; }
.mini-grid { display: flex; flex-wrap: wrap; margin-top: 8rpx; }
.mini-cell { width: 14.28%; height: 64rpx; display: flex; align-items: center; justify-content: center; box-sizing: border-box; border: 2rpx solid #ffffff; border-radius: 10rpx; background: #f1f5f9; }
.mini-cell.blank { background: transparent; }
.mini-day { font-size: 26rpx; color: #94a3b8; }
.mini-day.on { color: #ffffff; font-weight: bold; }
/* 月份筛选条（与我的申请页同款） */
.filter-bar { display: flex; margin: 0 24rpx 24rpx; }
.filter-picker { flex: 1; }
.filter-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 20rpx 24rpx; font-size: 30rpx; color: #1f2937; text-align: center; }
/* 底部固定保存栏（留出安全区） */
.bottom-spacer { height: 150rpx; }
.bottom-bar { position: fixed; left: 0; right: 0; bottom: 0; background: #ffffff; padding: 20rpx 24rpx 32rpx; padding-bottom: calc(32rpx + env(safe-area-inset-bottom)); box-shadow: 0 -4rpx 24rpx rgba(15, 23, 42, 0.08); display: flex; }
.flex1 { flex: 1; }
</style>
