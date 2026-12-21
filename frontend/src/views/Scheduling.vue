<script setup>
import { ref, computed, nextTick, onMounted, onUnmounted } from 'vue'
import { ArrowDown, ArrowUp, Calendar, Rank, Refresh } from '@element-plus/icons-vue'
import { api, currentMonth } from '../api.js'
import { useAppStore } from '../stores/app.js'
import { insertEmployee } from '../scheduling/employeeOrder.js'
import { useRowDrag } from '../scheduling/useRowDrag.js'
import { previewBatch, weekPairs } from '../scheduling/bulkScheduling.js'
const store = useAppStore()

const groups = ref([])
const groupId = ref('all')
const monthStr = ref(currentMonth()) // 默认打开当月，别写死月份，跨月/跨年会打开旧排班
const days = ref([])
const calendar = ref({})       // 节假日历例外日期：date -> {dayType, name, statutory}
const employees = ref([])
const shifts = ref([])
const grid = ref({})          // employeeId -> { date: shiftId }，无排班 = 休息
const snapshot = ref('{}')
const msg = ref('')
const busy = ref('')
const gridViewport = ref(null)
const focusedCell = ref(null)
const loadedScope = ref(null)
const canEdit = computed(() => store.canWrite && !busy.value)
const selected = ref(new Set())   // 形如 "员工ID|日期"
const rangeMode = ref(false)
const rangeStart = ref(null)
// 拖拽多选：按下拖动框选矩形；Shift+点击以最后锚点为起点框选；点行头选整行，点列头选整列
const dragAnchor = ref(null)
const dragging = ref(false)
const dragMoved = ref(false)
const lastAnchor = ref(null)
// 点已选中的格子时先记下，松开时若没拖动则取消该格（toggle off）
const togglePending = ref(null)
const batchShiftId = ref(null)
const pendingOps = ref([]) // 待保存的操作记录：{ type, label, shiftName, cellCount, employees, dateRange }
const empNameOf = id => employees.value.find(e => e.id === Number(id))?.name || String(id)
const shiftLabelOf = id => id ? (shiftsById.value[id]?.name || '') : '休息'
function recordOp(type, label, keys, shiftId) {
  const emps = [...new Set(keys.map(k => empNameOf(k.split('|')[0])))]
  const dates = keys.map(k => k.split('|')[1]).sort()
  pendingOps.value.push({
    type, label,
    shiftName: shiftId ? shiftLabelOf(shiftId) : '休息',
    cellCount: keys.length,
    employees: emps.slice(0, 5), employeeCount: emps.length,
    dateRange: dates.length ? `${dates[0]}~${dates[dates.length - 1]}` : '',
  })
}
const popup = ref({ visible: false, x: 0, y: 0, empId: null, date: '' })
const popupElement = ref(null)
let popupTrigger = null

const BULK_MODES = [
  { id: 'employee', label: '按员工', operation: 'ROW_FILL', hint: '为一位员工的连续日期设置班次，可跳过休息日。' },
  { id: 'date', label: '按日期', operation: 'COLUMN_FILL', hint: '为当前考勤组在指定日期统一设置班次。' },
  { id: 'selection', label: '已选格子', operation: 'BATCH_FILL', hint: '只应用到月度表格中已选中的格子。' },
  { id: 'week', label: '复制上周', operation: 'COPY_PREV_WEEK', hint: '按员工复制上周同一天的班次，休息也会覆盖到目标周。' },
]
const bulkMode = ref('employee')
const bulkTools = ref(null)
const rowEmpId = ref('')
const rowShiftId = ref(null)
const rowStart = ref('')
const rowEnd = ref('')
const rowSkipWeekend = ref(true)
const colDate = ref('')
const colShiftId = ref(null)
const copyWeekStart = ref('')

const shiftsById = computed(() => Object.fromEntries(shifts.value.map(s => [s.id, s])))
/** 某员工可用的班次：全部部门可用，或明确分配给了该员工所在部门。 */
const shiftsForEmp = empId => {
  const emp = employees.value.find(e => e.id === Number(empId))
  if (!emp) return shifts.value
  return shifts.value.filter(s => s.allDepartments || (s.departments || []).includes(emp.deptName))
}
/** 一批部门都可用的班次（取交集）：批量工具下拉用。 */
const shiftsForDepts = deptNames => {
  const ds = [...new Set(deptNames.filter(Boolean))]
  if (!ds.length) return shifts.value
  return shifts.value.filter(s => s.allDepartments || ds.every(d => (s.departments || []).includes(d)))
}
const selectedEmps = computed(() => [...new Set([...selected.value].map(k => Number(k.split('|')[0])))])
/** 批量选区下拉：只显示已选员工所在部门都可用的班次。 */
const batchShifts = computed(() => shiftsForDepts(selectedEmps.value.map(id => employees.value.find(e => e.id === id)?.deptName)))
/** 整行工具下拉：只显示该员工所在部门可用的班次。 */
const rowShifts = computed(() => rowEmpId.value ? shiftsForEmp(rowEmpId.value) : shifts.value)
/** 整列工具下拉：只显示全组员工所在部门都可用的班次。 */
const colShifts = computed(() => shiftsForDepts(employees.value.map(e => e.deptName)))
/** 格子弹框下拉：单格按该员工部门过滤；多格选区按已选员工部门取交集。 */
const popupShifts = computed(() => selected.value.size > 1 ? batchShifts.value : shiftsForEmp(popup.value.empId))
const savedRows = ref([])
const orderDirty = computed(() => employees.value.some((e, i) => e.id !== savedRows.value[i]?.id))
const employeeById = computed(() => new Map(employees.value.map(e => [e.id, e])))
const orderNeighbors = computed(() => {
  const result = new Map(), lastByDept = new Map()
  for (const e of employees.value) {
    const previous = lastByDept.get(e.deptName)
    result.set(e.id, { previous, next: undefined })
    if (previous !== undefined) result.get(previous).next = e.id
    lastByDept.set(e.deptName, e.id)
  }
  return result
})
const sameDepartment = (from, to) => employeeById.value.get(from).deptName === employeeById.value.get(to).deptName
const { sourceId: dragEmpId, target: dropTarget, start: startRowDrag, move: moveRowDrag, finish: finishRowDrag, cancel: cancelRowDrag } = useRowDrag(gridViewport, sameDepartment, (from, drop) => {
  if (drop.allowed) moveEmployee(from, drop.id, drop.edge)
  else msg.value = '只能在同一部门内调整员工顺序'
})
function moveEmployee(from, to, edge) {
  if (!canEdit.value) return
  const reordered = insertEmployee(employees.value, from, to, edge)
  if (reordered === employees.value) return
  employees.value = reordered
  msg.value = orderDirty.value ? '员工顺序已调整，保存后生效' : '已恢复保存的员工顺序'
}
function undoOrder() {
  employees.value = [...savedRows.value]
  msg.value = '已撤销未保存的员工排序，排班内容未改变'
}
async function saveOrder() {
  if (!canEdit.value || !orderDirty.value) return
  busy.value = 'order'
  try {
    const all = await api('/api/employees')
    const changed = new Set(employees.value.filter((e, i) => e.id !== savedRows.value[i].id).map(e => e.deptName))
    for (const deptName of changed) {
      const visible = employees.value.filter(e => e.deptName === deptName)
      const visibleIds = new Set(visible.map(e => e.id))
      // 考勤组只显示部分员工时，保留同部门其余员工在全局顺序中的位置。
      const department = all.filter(e => e.deptName === deptName)
      if (department.filter(e => visibleIds.has(e.id)).length !== visible.length) throw new Error('员工名单有变化，请重新加载后再排序')
      let i = 0
      const employeeIds = department.map(e => visibleIds.has(e.id) ? visible[i++].id : e.id)
      await api('/api/employees/order', { method: 'PUT', body: { deptName, employeeIds } })
      i = 0
      savedRows.value = savedRows.value.map(e => e.deptName === deptName ? visible[i++] : e)
    }
    msg.value = '员工顺序已保存'
  } catch (e) { msg.value = '员工顺序未全部保存：' + e.message }
  finally { busy.value = '' }
}
const dirty = computed(() => JSON.stringify(grid.value) !== snapshot.value)
const weekNames = ['日', '一', '二', '三', '四', '五', '六']
const fmtLocal = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
const isWeekendDay = d => { const w = new Date(d + 'T00:00:00').getDay(); return w === 0 || w === 6 }
/** 休息日判定与后端 WorkCalendarService 一致：放假日/公司假休、调休上班日不休、其余看周末。 */
const isRestDay = d => {
  const ex = calendar.value[d]
  if (ex) return ex.dayType !== 'ADJUSTED_WORKDAY'
  return isWeekendDay(d)
}
const weekday = d => weekNames[new Date(d + 'T00:00:00').getDay()]
const todayStr = fmtLocal(new Date())
const dayColumns = computed(() => days.value.map(date => {
  const ex = calendar.value[date]
  return { date, weekend: isRestDay(date), today: date === todayStr, week: weekday(date),
    calName: ex ? (ex.dayType === 'ADJUSTED_WORKDAY' ? '班' : ex.name) : '',
    statutory: !!ex?.statutory }
}))
/** 某员工本月已排班次的计划工时合计（行末“合计”列）。 */
const totalHours = empId => {
  let t = 0
  for (const shiftId of Object.values(grid.value[empId] || {})) t += shiftsById.value[shiftId]?.workHours || 0
  return Math.round(t * 100) / 100
}
const cellKey = (empId, date) => `${empId}|${date}`
const getShift = (empId, date) => grid.value[empId]?.[date] ?? null

function markClean() { snapshot.value = JSON.stringify(grid.value) }

async function loadGroups() {
  groups.value = await api('/api/employees/groups')
  // 部门负责人没有「全部员工」选项，当前组不在列表里时默认选第一个组；
  // 管理员/HR 默认停在「全部员工」，别被自动切到第一个组（可能是刚建的空组）
  if (groups.value.length && !groups.value.some(g => g.groupId === groupId.value)) {
    if (store.isDeptManager) groupId.value = groups.value[0].groupId
    else if (groupId.value !== 'all') groupId.value = 'all'
  }
}
async function loadGrid() {
  const [year, month] = monthStr.value.split('-').map(Number)
  const [data, cal] = await Promise.all([
    api(`/api/schedules/grid?groupId=${encodeURIComponent(groupId.value)}&year=${year}&month=${month}`),
    api(`/api/work-calendar?year=${year}&month=${month}`).catch(() => ({})),
  ])
  calendar.value = cal || {}
  days.value = data.days
  employees.value = data.employees
  shifts.value = data.shifts
  grid.value = {}
  for (const e of employees.value) grid.value[e.id] = {}
  for (const [empId, cells] of Object.entries(data.cells)) {
    if (!grid.value[empId]) grid.value[empId] = {}
    for (const [date, shiftId] of Object.entries(cells)) {
      if (shiftId != null) grid.value[empId][date] = shiftId
    }
  }
  selected.value = new Set()
  pendingOps.value = []
  savedRows.value = [...employees.value]
  rowEmpId.value = ''
  rowShiftId.value = colShiftId.value = batchShiftId.value = null
  focusedCell.value = employees.value.length && days.value.length ? cellKey(employees.value[0].id, days.value[0]) : null
  lastAnchor.value = null
  rangeStart.value = null
  loadedScope.value = { group: groupId.value, month: monthStr.value }
  popup.value.visible = false
  rowStart.value = days.value[0] || ''
  rowEnd.value = days.value[days.value.length - 1] || ''
  colDate.value = days.value[0] || ''
  copyWeekStart.value = copyWeeks.value[0] ?? ''
  markClean()
  msg.value = `已加载 ${data.employees.length} 人 × ${days.value.length} 天（${year} 年 ${month} 月）`
}
async function reload({ refreshGroups = false } = {}) {
  if (busy.value) return
  const restoreScope = () => {
    if (loadedScope.value) {
      groupId.value = loadedScope.value.group
      monthStr.value = loadedScope.value.month
    }
  }
  if (!monthStr.value || ((dirty.value || orderDirty.value) && !confirm('有未保存的排班或员工顺序，确定放弃修改吗？'))) {
    restoreScope()
    return
  }
  cancelRowDrag()
  busy.value = 'load'
  try {
    if (refreshGroups) await loadGroups()
    await loadGrid()
    gridViewport.value.scrollTo(0, 0)
  } catch (e) {
    restoreScope()
    msg.value = '加载失败：' + e.message
  } finally { busy.value = '' }
}
function jumpToDate() {
  const el = gridViewport.value
  const header = el.querySelector('[aria-current="date"]')
  const pinned = el.querySelector('.emp-col')
  const left = header ? el.scrollLeft + header.getBoundingClientRect().left - pinned.getBoundingClientRect().right : 0
  el.scrollTo({ left, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' })
}

/** 矩形选区：两个格子之间员工 × 日期围成的矩形。 */
function rectKeys(empId1, date1, empId2, date2) {
  const empIds = employees.value.map(e => e.id)
  const e1 = empIds.indexOf(Number(empId1)), e2 = empIds.indexOf(Number(empId2))
  const d1 = days.value.indexOf(date1), d2 = days.value.indexOf(date2)
  const sel = new Set()
  if (e1 < 0 || e2 < 0 || d1 < 0 || d2 < 0) return sel
  for (let i = Math.min(e1, e2); i <= Math.max(e1, e2); i++) {
    for (let j = Math.min(d1, d2); j <= Math.max(d1, d2); j++) sel.add(cellKey(empIds[i], days.value[j]))
  }
  return sel
}

/** 框选模式（旧方式）：两次点击定矩形，选完自动弹出班次选择。 */
function onCellClickRangeMode(empId, date, ev) {
  const key = cellKey(empId, date)
  if (!rangeStart.value) { rangeStart.value = key; selected.value = new Set([key]); msg.value = '已选矩形起点，再点一个格子定终点'; return }
  const [sEmp, sDate] = rangeStart.value.split('|')
  selected.value = rectKeys(sEmp, sDate, empId, date)
  rangeStart.value = null
  msg.value = `已框选 ${selected.value.size} 格，选班次后应用到全部已选格子`
  openBatchPopup(empId, date, ev)
}

/** 在指定位置弹出班次选择（批量选区用）：选班次后应用到全部已选格子，关闭则保留选区。 */
function openBatchPopup(empId, date, ev) {
  popupTrigger = ev?.detail === 0 ? ev.currentTarget : null
  const box = popupTrigger?.getBoundingClientRect()
  const x = box ? box.left : (ev?.clientX ?? 16)
  const y = box ? box.bottom : (ev?.clientY ?? 16)
  popup.value = {
    visible: true,
    x: Math.max(8, Math.min(x, window.innerWidth - 248)),
    y: Math.max(8, Math.min(y, window.innerHeight - 300)),
    empId, date,
  }
  if (popupTrigger) nextTick(() => popupElement.value?.querySelector('button')?.focus())
}

/** 按下格子：人事只读，不可改排班；框选模式走两次点击；Shift+点击以最后锚点框选并自动弹班次选择；否则开始拖拽选区。 */
function onCellMouseDown(empId, date, ev) {
  if (!canEdit.value || ev.button !== 0) return
  if (rangeMode.value) { onCellClickRangeMode(empId, date, ev); return }
  if (ev.shiftKey && lastAnchor.value) {
    const [aEmp, aDate] = lastAnchor.value.split('|')
    selected.value = rectKeys(aEmp, aDate, empId, date)
    msg.value = `已选 ${selected.value.size} 格，选班次后应用到全部已选格子`
    openBatchPopup(empId, date, ev)
    return
  }
  const key = cellKey(empId, date)
  // 点已选中的格子：先不改选区；松开时若没拖动则取消该格（toggle off），
  // 若拖动了则以该格为起点重新框选
  if (selected.value.has(key) && selected.value.size > 0) {
    togglePending.value = key
    dragging.value = true
    dragMoved.value = false
    dragAnchor.value = key
    lastAnchor.value = key
    return
  }
  togglePending.value = null
  dragging.value = true
  dragMoved.value = false
  dragAnchor.value = key
  lastAnchor.value = dragAnchor.value
  selected.value = new Set([dragAnchor.value])
}
/** 拖动经过格子：把锚点到当前格的矩形设为选区。 */
function onCellMouseEnter(empId, date) {
  if (!dragging.value || rangeMode.value || !dragAnchor.value) return
  const [aEmp, aDate] = dragAnchor.value.split('|')
  const sel = rectKeys(aEmp, aDate, empId, date)
  if (sel.size > 1) { dragMoved.value = true; togglePending.value = null }
  selected.value = sel
}
/** 松开鼠标：点已选中的格子且没拖动 = 取消该格；没拖动过就是普通单击，选中该格并弹出班次选择；拖出选区后也自动弹出班次选择。 */
function onCellMouseUp(empId, date, ev) {
  if (!dragging.value) return
  dragging.value = false
  if (togglePending.value && !dragMoved.value) {
    const key = togglePending.value
    togglePending.value = null
    const next = new Set(selected.value)
    next.delete(key)
    selected.value = next
    lastAnchor.value = key
    msg.value = next.size ? `已取消该格选择，还剩 ${next.size} 格` : '已取消选择'
    return
  }
  togglePending.value = null
  if (!dragMoved.value) {
    selected.value = new Set([cellKey(empId, date)])
    openBatchPopup(empId, date, ev)
  } else {
    msg.value = `已选 ${selected.value.size} 格，选班次后应用到全部已选格子`
    openBatchPopup(empId, date, ev)
  }
}
function activateDate(empId, date, event) {
  // 鼠标点击由 mousedown/mouseup 处理，键盘激活只有 click。
  if (event.detail !== 0 || !canEdit.value) return
  if (rangeMode.value) { onCellClickRangeMode(empId, date, event); return }
  const key = cellKey(empId, date)
  lastAnchor.value = key
  selected.value = new Set([key])
  openBatchPopup(empId, date, event)
}
function navigateDate(empId, date, event) {
  const directions = { ArrowLeft: [0, -1], ArrowRight: [0, 1], ArrowUp: [-1, 0], ArrowDown: [1, 0] }
  const direction = directions[event.key]
  if (!direction) return
  event.preventDefault()
  const r = employees.value.findIndex(e => e.id === empId) + direction[0]
  const c = days.value.indexOf(date) + direction[1]
  const target = gridViewport.value.querySelector(`tbody tr:nth-child(${r + 1}) td:nth-child(${c + 2}) .date-button`)
  if (r >= 0 && c >= 0) target?.focus()
}
/** 在表格外松开鼠标：只结束拖拽，不弹班次选择。 */
function endDrag() { dragging.value = false; togglePending.value = null }
/** 按 Esc 清空选区（弹框打开时先关弹框）；点表格外空白处也清空选区（批量工具栏与弹框内点击除外）。 */
function onKeyDown(ev) {
  if (ev.key === 'Escape') {
    if (cancelRowDrag()) return
    if (selected.value.size) clearSelection()
    closePopup()
  }
}
function onDocumentClick(ev) {
  if (popup.value.visible || !selected.value.size) return
  if (ev.target.closest('.grid-wrap, .batch-bar, .cell-popup')) return
  clearSelection()
}

/** 点行头（员工名）选中/取消整行；点列头（日期）选中/取消整列。选出格子后自动弹出班次选择。 */
function toggleRow(empId, ev) {
  if (!store.canWrite) { msg.value = store.isEmployee ? '普通员工仅可查看自己的排班，不能修改' : '人事角色仅可查看排班，不能修改'; return }
  const keys = days.value.map(d => cellKey(empId, d))
  const all = keys.every(k => selected.value.has(k))
  const next = new Set(selected.value)
  keys.forEach(k => all ? next.delete(k) : next.add(k))
  selected.value = next
  if (all) { msg.value = '已取消该员工整行的选择' } else {
    msg.value = `已选该员工整行 ${keys.length} 格，选班次后应用到全部已选格子`
    openBatchPopup(empId, days.value[0] || '', ev)
  }
}
function toggleColumn(date, ev) {
  if (!store.canWrite) { msg.value = store.isEmployee ? '普通员工仅可查看自己的排班，不能修改' : '人事角色仅可查看排班，不能修改'; return }
  const keys = employees.value.map(e => cellKey(e.id, date))
  const all = keys.every(k => selected.value.has(k))
  const next = new Set(selected.value)
  keys.forEach(k => all ? next.delete(k) : next.add(k))
  selected.value = next
  if (all) { msg.value = '已取消该天整列的选择' } else {
    msg.value = `已选 ${date} 全组 ${keys.length} 格，选班次后应用到全部已选格子`
    openBatchPopup(employees.value[0]?.id ?? null, date, ev)
  }
}
const bulkTool = computed(() => BULK_MODES.find(mode => mode.id === bulkMode.value))
const shiftFields = {
  employee: { choice: rowShiftId, options: rowShifts },
  date: { choice: colShiftId, options: colShifts },
  selection: { choice: batchShiftId, options: batchShifts },
}
const currentShiftField = computed(() => shiftFields[bulkMode.value])
const bulkShift = computed({
  get: () => currentShiftField.value.choice.value,
  set: value => { currentShiftField.value.choice.value = value },
})
const bulkShiftOptions = computed(() => currentShiftField.value.options.value)
const copyWeeks = computed(() => days.value.filter(date => weekPairs(days.value, date).length))
const bulkPlan = computed(() => {
  const mode = bulkMode.value
  if (!employees.value.length) return { hint: '当前考勤组没有可排班的员工。' }
  if (mode === 'week') {
    const pairs = weekPairs(days.value, copyWeekStart.value)
    if (!pairs.length) return { hint: '请选择可复制的目标周。源周必须在当前月份。' }
    const cells = employees.value.flatMap(e => pairs.map(p => ({ employeeId: e.id, date: p.to, shiftId: getShift(e.id, p.from) })))
    return { ...previewBatch(cells, getShift), label: `复制 ${pairs[0].from} 至 ${pairs.at(-1).from} 的排班至目标周`, shiftId: null }
  }
  let targets
  if (mode === 'employee') {
    const from = days.value.indexOf(rowStart.value), to = days.value.indexOf(rowEnd.value)
    if (!rowEmpId.value || from < 0 || from > to) return { hint: '请选择员工及本月内有效的起止日期。' }
    targets = days.value.slice(from, to + 1).filter(date => !rowSkipWeekend.value || !isRestDay(date))
      .map(date => ({ employeeId: rowEmpId.value, date }))
  } else if (mode === 'date') {
    if (!days.value.includes(colDate.value)) return { hint: '请选择本月日期。' }
    targets = employees.value.map(e => ({ employeeId: e.id, date: colDate.value }))
  } else {
    if (!selected.value.size) return { hint: '请先在月度表格中选择格子，或使用下方的“选中工作日”。' }
    targets = [...selected.value].map(key => {
      const [id, date] = key.split('|')
      return { employeeId: Number(id), date }
    })
  }
  const choice = bulkShift.value
  const allowed = bulkShiftOptions.value
  if (!targets.length) return { hint: '该范围没有可排班的日期，请检查是否跳过了周末。' }
  if (choice === null) return { hint: '请选择班次；如需清除排班，请明确选择“休息”。' }
  if (choice !== '' && !allowed.some(shift => shift.id === choice)) return { hint: '该班次不适用于当前范围，请重新选择。' }
  const shiftId = choice === '' ? null : choice
  const cells = targets.map(target => ({ ...target, shiftId }))
  return { ...previewBatch(cells, getShift), label: `${bulkTool.value.label}：${shiftLabelOf(shiftId)}`, shiftId }
})
function applyBulkPlan() {
  const plan = bulkPlan.value
  if (!canEdit.value || !plan.changes?.length) return
  recordOp(bulkTool.value.operation, plan.label, plan.changes.map(cell => cellKey(cell.employeeId, cell.date)), plan.shiftId)
  for (const { employeeId, date, shiftId } of plan.changes) {
    if (shiftId === null) delete grid.value[employeeId][date]
    else grid.value[employeeId][date] = shiftId
  }
  msg.value = `已应用 ${plan.changes.length} 格到排班草稿，请点“保存整月排班”提交。`
}
function openSelectionTools() {
  bulkMode.value = 'selection'
  bulkTools.value.open = true
  bulkTools.value.querySelector('summary').focus()
}
/** 全选当月所有工作日格子（跳过休息日，含放假日；调休上班日算工作日）。 */
function selectAllWorkdays() {
  const sel = new Set()
  for (const e of employees.value) {
    for (const d of days.value) {
      if (!isRestDay(d)) sel.add(cellKey(e.id, d))
    }
  }
  selected.value = sel
  msg.value = `已选中工作日 ${sel.size} 格`
}
function clearSelection() {
  selected.value = new Set()
  rangeStart.value = null
  msg.value = '已清空选择'
}
function closePopup() {
  popup.value.visible = false
  popupTrigger?.focus({ preventScroll: true })
  popupTrigger = null
}

/** 给一批格子排班：shiftId 为空表示休息（清除）。 */
function applyToKeys(keys, shiftId) {
  for (const key of keys) {
    const [empId, date] = key.split('|')
    if (shiftId) grid.value[empId][date] = Number(shiftId)
    else delete grid.value[empId][date]
  }
}
function applyPopup(shiftId) {
  const key = cellKey(popup.value.empId, popup.value.date)
  const targets = selected.value.has(key) && selected.value.size > 1 ? [...selected.value] : [key]
  if (targets.length === 1) {
    recordOp('SINGLE_CELL', `${empNameOf(popup.value.empId)} ${popup.value.date} 改为 ${shiftLabelOf(shiftId)}`, targets, shiftId)
  } else {
    recordOp('BATCH_FILL', `框选 ${targets.length} 格改为 ${shiftLabelOf(shiftId)}`, targets, shiftId)
  }
  applyToKeys(targets, shiftId)
  msg.value = shiftId ? `已排 ${shiftsById.value[shiftId]?.name || ''}（${targets.length} 格，未保存）` : `已设为休息（${targets.length} 格，未保存）`
  closePopup()
}
function clearMonth() {
  if (!store.canWrite) { msg.value = store.isEmployee ? '普通员工仅可查看自己的排班，不能修改' : '人事角色仅可查看排班，不能修改'; return }
  if (!confirm('确定清空本月全部排班吗？保存后才生效。')) return
  recordOp('CLEAR_MONTH', '清空本月全部排班', employees.value.flatMap(e => days.value.map(d => cellKey(e.id, d))), null)
  for (const e of employees.value) grid.value[e.id] = {}
  msg.value = '已清空本月（未保存）'
}
async function save() {
  if (!canEdit.value || !dirty.value) return
  cancelRowDrag()
  busy.value = 'schedule'
  try {
    const [year, month] = monthStr.value.split('-').map(Number)
    const cells = []
    for (const e of employees.value) {
      for (const [date, shiftId] of Object.entries(grid.value[e.id] || {})) {
        cells.push({ employeeId: e.id, date, shiftId })
      }
    }
    const r = await api('/api/schedules/grid', {
      method: 'POST',
      body: { groupId: groupId.value, year, month, cells, operations: pendingOps.value },
    })
    markClean()
    pendingOps.value = []
    msg.value = `已保存：${r.employees} 人，${r.schedules} 条排班，本次变更 ${r.changeCount ?? '?'} 处（详见操作日志）`
  } catch (e) { msg.value = '保存失败：' + e.message }
  finally { busy.value = '' }
}
onMounted(() => { window.addEventListener('mouseup', endDrag); window.addEventListener('keydown', onKeyDown); document.addEventListener('click', onDocumentClick); reload({ refreshGroups: true }) })
onUnmounted(() => { window.removeEventListener('mouseup', endDrag); window.removeEventListener('keydown', onKeyDown); document.removeEventListener('click', onDocumentClick) })
</script>
<template>
  <div class="schedule-page">
    <header class="schedule-header">
      <div>
        <p class="schedule-kicker">月度工作台</p>
        <h2>排班管理</h2>
        <p class="schedule-subtitle">选定考勤组和月份，按员工与日期查看或安排班次。</p>
      </div>
    </header>
    <section class="schedule-filters" aria-label="排班筛选">
      <label>考勤组
        <select v-model="groupId" :disabled="!!busy" @change="reload()">
          <option v-if="store.isAdmin || store.isHr" value="all">全部员工</option>
          <option v-for="g in groups" :key="g.groupId" :value="g.groupId">{{ g.name }}（{{ g.employeeCount }} 人）</option>
        </select>
      </label>
      <label>月份<input type="month" v-model="monthStr" :disabled="!!busy" @change="reload()" /></label>
      <button :disabled="!!busy" @click="reload({ refreshGroups: true })"><Refresh aria-hidden="true" />重新加载</button>
      <RouterLink to="/shifts">班次管理 →</RouterLink>
    </section>
    <details v-if="store.canWrite" ref="bulkTools" class="schedule-tools batch-bar">
      <summary>批量排班工具 <span>先预览，再应用到草稿</span></summary>
      <div class="bulk-content">
        <div class="bulk-modes" role="group" aria-label="批量排班方式">
          <button v-for="mode in BULK_MODES" :key="mode.id" type="button" :aria-pressed="bulkMode === mode.id" :disabled="!!busy" @click="bulkMode = mode.id">
            {{ mode.label }}<span v-if="mode.id === 'selection' && selected.size" class="selection-count">{{ selected.size }}</span>
          </button>
        </div>
        <p class="bulk-hint">{{ bulkTool.hint }}</p>
        <fieldset :disabled="!!busy" class="bulk-fields" :aria-label="bulkTool.label">
          <template v-if="bulkMode === 'employee'">
            <label>员工
              <select v-model="rowEmpId" aria-label="员工" @change="rowShiftId = null">
                <option value="" disabled>请选择员工</option>
                <option v-for="e in employees" :key="e.id" :value="e.id">{{ e.name }}（{{ e.deptName }}）</option>
              </select>
            </label>
            <label>开始日期<input type="date" v-model="rowStart" :min="days[0]" :max="days.at(-1)" /></label>
            <label>结束日期<input type="date" v-model="rowEnd" :min="days[0]" :max="days.at(-1)" /></label>
          </template>
          <label v-else-if="bulkMode === 'date'">日期<input type="date" v-model="colDate" :min="days[0]" :max="days.at(-1)" /></label>
          <label v-else-if="bulkMode === 'week'">目标周一
            <select v-model="copyWeekStart" aria-label="目标周一">
              <option v-if="!copyWeeks.length" value="" disabled>当前月份暂无可用目标周</option>
              <option v-for="week in copyWeeks" :key="week" :value="week">{{ week }}</option>
            </select>
          </label>
          <label v-if="bulkMode !== 'week'">班次
            <select v-model="bulkShift" aria-label="班次">
              <option :value="null" disabled>请选择班次</option>
              <option v-for="s in bulkShiftOptions" :key="s.id" :value="s.id">{{ s.name }}（{{ s.startTime }}–{{ s.endTime }}）</option>
              <option value="">休息（清除已有班次）</option>
            </select>
          </label>
          <label v-if="bulkMode === 'employee'" class="bulk-check"><input type="checkbox" v-model="rowSkipWeekend" /> 跳过休息日</label>
          <div v-if="bulkMode === 'selection'" class="schedule-actions bulk-selection">
            <button type="button" :disabled="!employees.length" @click="selectAllWorkdays">选中工作日</button>
            <button type="button" :disabled="!selected.size" @click="clearSelection">清空选择</button>
          </div>
        </fieldset>
        <div class="bulk-preview">
          <div aria-live="polite">
            <strong>影响预览</strong>
            <p v-if="bulkPlan.hint">{{ bulkPlan.hint }}</p>
            <template v-else>
              <p>{{ bulkPlan.employeeCount }} 人 · 覆盖 {{ bulkPlan.cellCount }} 格 · 实际改动 {{ bulkPlan.changes.length }} 格</p>
              <p>{{ bulkPlan.from }}<template v-if="bulkPlan.from !== bulkPlan.to"> 至 {{ bulkPlan.to }}</template> · {{ bulkPlan.label }}</p>
            </template>
          </div>
          <button class="primary" type="button" :disabled="!!busy || !bulkPlan.changes?.length" @click="applyBulkPlan">应用到表格</button>
        </div>
        <div class="bulk-danger"><button class="clear-month" type="button" :disabled="!!busy || !employees.length" @click="clearMonth">清空本月排班</button></div>
      </div>
    </details>

    <section class="schedule-board" aria-labelledby="schedule-grid-title">
      <header class="board-header">
        <div>
          <h3 id="schedule-grid-title">月度排班表</h3>
          <p>{{ employees.length }} 人 · {{ days.length }} 天<span v-if="store.isHr"> · 人事只读</span><span v-else-if="store.isEmployee"> · 我的排班（只读）</span><span v-else-if="store.isDeptManager"> · {{ store.managedDept }}</span></p>
        </div>
        <div class="schedule-actions">
          <label v-if="store.canWrite" title="点两个日期格选出矩形"><input type="checkbox" v-model="rangeMode" :disabled="!!busy" @change="rangeStart = null" /> 两点框选</label>
          <button :disabled="!days.length || !!busy" @click="jumpToDate"><Calendar aria-hidden="true" />{{ days.includes(todayStr) ? '定位今日' : '返回月初' }}</button>
        </div>
      </header>
      <div v-if="store.canWrite" class="save-bar" role="group" aria-label="保存月度排班表">
        <div class="save-state">
          <span v-if="dirty" class="pending-pill">排班未保存</span>
          <span v-if="orderDirty" class="pending-pill">顺序未保存</span>
          <span v-if="!dirty && !orderDirty">暂无未保存修改</span>
        </div>
        <div class="schedule-actions">
          <button v-if="orderDirty" :disabled="!!busy" @click="undoOrder">撤销排序</button>
          <button :disabled="!orderDirty || !!busy" @click="saveOrder">{{ busy === 'order' ? '保存顺序中…' : '保存员工顺序' }}</button>
          <button class="primary" :disabled="!dirty || !!busy" @click="save">{{ busy === 'schedule' ? '保存排班中…' : '保存整月排班' }}</button>
        </div>
      </div>
      <p v-if="store.canWrite" class="board-help">点击日期格排班，拖动日期格或按 Shift 点击可框选；用员工名前的把手调整同部门顺序，按 Esc 取消。</p>
      <p class="schedule-status" role="status">{{ dragEmpId !== null ? (dropTarget?.allowed === false ? '不能跨部门调整顺序' : `正在移动 ${employeeById.get(dragEmpId).name} · 按 Esc 取消`) : (busy === 'load' ? '正在加载排班…' : msg) }}</p>

    <div ref="gridViewport" class="grid-wrap" :class="{ 'row-dragging': dragEmpId !== null }" tabindex="0" role="region" aria-label="可滚动的排班表" :aria-busy="busy === 'load'">
      <table v-if="employees.length" class="grid" aria-labelledby="schedule-grid-title">
        <thead>
          <tr>
            <th scope="col" class="emp-col" title="点员工名可选中或取消整行">员工 / 部门</th>
            <th v-for="d in dayColumns" :key="d.date" scope="col" :class="{ weekend: d.weekend, today: d.today }"
                class="col-head" :aria-current="d.today ? 'date' : undefined" :title="d.date">
              <button v-if="store.canWrite" type="button" class="heading-button" :disabled="!!busy" @click="toggleColumn(d.date, $event)">{{ d.date.slice(8) }}<small>周{{ d.week }}</small><small v-if="d.calName" class="cal-name" :class="{ statutory: d.statutory }">{{ d.calName }}</small></button>
              <span v-else class="heading-button">{{ d.date.slice(8) }}<small>周{{ d.week }}</small><small v-if="d.calName" class="cal-name" :class="{ statutory: d.statutory }">{{ d.calName }}</small></span>
            </th>
            <th scope="col" class="total-col">工时合计</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="e in employees" :key="e.id" :data-employee-id="e.id"
              :class="{ 'drag-source': dragEmpId === e.id, 'drop-before': dropTarget?.id === e.id && dropTarget.allowed && dropTarget.edge === 'before', 'drop-after': dropTarget?.id === e.id && dropTarget.allowed && dropTarget.edge === 'after', 'drop-blocked': dropTarget?.id === e.id && !dropTarget.allowed }">
            <th scope="row" class="emp-col row-head">
              <div class="employee-cell">
                <button v-if="store.canWrite" type="button" class="drag-handle icon-button" :disabled="!!busy || (orderNeighbors.get(e.id).previous == null && orderNeighbors.get(e.id).next == null)"
                  :aria-label="`拖动排序：${e.name}`" title="拖动调整同部门顺序，也可用上下箭头"
                  @pointerdown="startRowDrag(e.id, $event)" @pointermove="moveRowDrag" @pointerup="finishRowDrag" @pointercancel="cancelRowDrag" @lostpointercapture="cancelRowDrag"><Rank aria-hidden="true" /></button>
                <button v-if="store.canWrite" type="button" class="employee-name" :disabled="!!busy" @click="toggleRow(e.id, $event)">{{ e.name }}<small>{{ e.deptName }}</small></button>
                <span v-else class="employee-name">{{ e.name }}<small>{{ e.deptName }}</small></span>
                <div v-if="store.canWrite" class="order-btns">
                  <button type="button" class="icon-button" :aria-label="`${e.name} 上移`" title="上移" :disabled="!!busy || orderNeighbors.get(e.id).previous == null" @click="moveEmployee(e.id, orderNeighbors.get(e.id).previous, 'before')"><ArrowUp aria-hidden="true" /></button>
                  <button type="button" class="icon-button" :aria-label="`${e.name} 下移`" title="下移" :disabled="!!busy || orderNeighbors.get(e.id).next == null" @click="moveEmployee(e.id, orderNeighbors.get(e.id).next, 'after')"><ArrowDown aria-hidden="true" /></button>
                </div>
              </div>
            </th>
            <td v-for="d in dayColumns" :key="d.date" class="date-cell"
                :class="{ weekend: d.weekend, today: d.today, selected: selected.has(cellKey(e.id, d.date)), assigned: getShift(e.id, d.date) }"
                :style="getShift(e.id, d.date) ? { '--shift-color': shiftsById[getShift(e.id, d.date)]?.color || '#0f766e' } : {}"
                :title="`${e.name} · ${d.date} · ${shiftLabelOf(getShift(e.id, d.date))}`"
                @mousedown.left.prevent="onCellMouseDown(e.id, d.date, $event)"
                @mouseenter="onCellMouseEnter(e.id, d.date)"
                @mouseup.left="onCellMouseUp(e.id, d.date, $event)">
              <button v-if="store.canWrite" type="button" class="date-button" :tabindex="focusedCell === cellKey(e.id, d.date) ? 0 : -1" :disabled="!!busy"
                :aria-label="`${e.name} · ${d.date} · ${shiftLabelOf(getShift(e.id, d.date))}`" @focus="focusedCell = cellKey(e.id, d.date)" @keydown="navigateDate(e.id, d.date, $event)" @click="activateDate(e.id, d.date, $event)">
                <span v-if="getShift(e.id, d.date)" class="cell-shift">{{ shiftLabelOf(getShift(e.id, d.date)) }}</span><span v-else class="rest-mark" aria-hidden="true">·</span>
              </button>
              <span v-else-if="getShift(e.id, d.date)" class="cell-shift">{{ shiftLabelOf(getShift(e.id, d.date)) }}</span>
              <span v-else class="rest-mark" aria-hidden="true">·</span>
            </td>
            <td class="total-col">{{ totalHours(e.id) }} 小时</td>
          </tr>
        </tbody>
      </table>
      <p v-else class="empty-grid">{{ busy === 'load' ? '正在加载…' : '该组暂无员工，请到人员管理添加或同步员工。' }}</p>
    </div>
    <div class="row selection-bar batch-bar" v-if="selected.size && canEdit">
      <b>已选 {{ selected.size }} 格</b>
      <button @click="openSelectionTools">批量编辑已选格子</button>
      <button @click="clearSelection">清空选择</button>
    </div>
    <footer v-if="shifts.length" class="shift-legend" aria-label="班次图例">
      <span v-for="s in shifts" :key="s.id"><i :style="{ backgroundColor: s.color }" aria-hidden="true"></i>{{ s.name }}</span><span>· 休息</span>
    </footer>
    </section>
  </div>

  <div v-if="popup.visible" class="overlay" @click="closePopup"></div>
  <div v-if="popup.visible" ref="popupElement" class="cell-popup" role="dialog" aria-label="选择班次" :style="{ left: popup.x + 'px', top: popup.y + 'px' }">
    <p><b>{{ popup.date }}</b> 排什么班？<span v-if="selected.size > 1">（将应用到已选 {{ selected.size }} 格）</span></p>
    <button v-for="s in popupShifts" :key="s.id" @click="applyPopup(s.id)"
            :style="{ borderColor: s.color }">
      {{ s.name }} {{ s.startTime }}-{{ s.endTime }}<span v-if="s.overnight">（跨夜）</span>
    </button>
    <button @click="applyPopup(null)">休息（清除）</button>
    <button @click="closePopup">取消</button>
  </div>
</template>
<style scoped>
.schedule-page { --line: #dbe7e4; --quiet: #536762; --emp-width: 148px; display: grid; min-width: 0; gap: 12px; color: #19342f; }
.schedule-header, .schedule-filters, .schedule-tools, .schedule-board { min-width: 0; border: 1px solid var(--line); border-radius: 14px; background: #fff; }
.schedule-header { display: flex; justify-content: space-between; align-items: flex-end; flex-wrap: wrap; gap: 12px; padding: 20px; background: linear-gradient(120deg, #ecf8f3, #fff 72%); }
.schedule-kicker { margin: 0 0 3px; color: var(--accent); font-size: 12px; font-weight: 700; }
.schedule-header h2 { margin: 0; font-size: 25px; }
.schedule-subtitle, .board-header p { margin: 5px 0 0; color: var(--quiet); font-size: 13px; line-height: 1.5; }
.schedule-actions, .schedule-filters { display: flex; align-items: center; flex-wrap: wrap; gap: 7px; }
.schedule-actions label, .schedule-filters label { font-size: 13px; }
.schedule-actions label { white-space: nowrap; }
.schedule-filters { padding: 11px 14px; gap: 10px; }
.schedule-filters label, .schedule-filters button, .schedule-actions button { display: inline-flex; align-items: center; gap: 5px; }
.schedule-filters a { margin-inline-start: auto; font-size: 13px; color: var(--accent); }
.schedule-filters svg, .schedule-actions svg, .icon-button svg { width: 15px; height: 15px; }
.pending-pill { padding: 4px 8px; background: #fff4db; border-radius: 999px; color: #865412; font-size: 12px; white-space: nowrap; }
.schedule-tools summary { padding: 12px 14px; cursor: pointer; font-weight: 650; font-size: 14px; }
.schedule-tools summary span { margin-inline-start: 6px; color: var(--quiet); font-weight: 400; font-size: 12px; }
.bulk-content { padding: 0 14px 10px; }
.bulk-modes { display: flex; flex-wrap: wrap; gap: 5px; padding: 5px; border-radius: 9px; background: #f2f7f5; }
.bulk-modes button { padding: 6px 10px; border-color: transparent; background: transparent; color: #29433e; }
.bulk-modes button[aria-pressed='true'] { border-color: #adcfc5; color: var(--accent); background: #fff; font-weight: 650; }
.selection-count { margin-inline-start: 4px; color: var(--accent); font-size: 11px; }
.bulk-hint { margin: 10px 0; color: var(--quiet); font-size: 13px; }
.bulk-fields { display: flex; align-items: end; flex-wrap: wrap; gap: 8px 12px; border: 0; margin: 0; padding: 0 0 12px; min-width: 0; }
.bulk-fields label { display: grid; gap: 4px; min-width: 0; max-width: 100%; font-size: 13px; }
.bulk-fields input, .bulk-fields select { max-width: 100%; }
.bulk-fields .bulk-check { display: flex; align-items: center; padding-block: 7px; }
.bulk-selection { align-self: end; }
.bulk-preview, .save-bar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.bulk-preview { border: 1px solid var(--line); border-radius: 9px; padding: 9px 10px; background: #f5faf8; font-size: 13px; }
.bulk-preview p { margin: 4px 0 0; color: var(--quiet); overflow-wrap: anywhere; }
.bulk-danger { display: flex; justify-content: end; margin-top: 8px; }
.clear-month { padding: 5px 8px; background: transparent; border-color: transparent; color: #9f1239; font-size: 12px; }
.clear-month:hover:not(:disabled) { background: #fff1f2; }
.save-bar { margin: 0 14px 5px; padding: 8px 10px; background: #f2f8f6; border: 1px solid var(--line); border-radius: 9px; }
.save-state { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; color: var(--quiet); font-size: 12px; }
.save-bar button { padding: 6px 9px; }
.schedule-board { overflow: hidden; }
.board-header { padding: 13px 14px 8px; display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; }
.board-header h3 { margin: 0; font-size: 17px; }
.board-help, .schedule-status { margin: 0; background: #fff; padding: 4px 14px; color: var(--quiet); font-size: 12px; line-height: 1.6; }
.schedule-status { color: var(--accent); min-height: 27px; }
.selection-bar { background: var(--accent-soft); border-top: 1px solid var(--line); margin: 0; padding: 7px 12px; font-size: 13px; }
.grid-wrap { max-height: min(65dvh, 660px); overflow: auto; border-block: 1px solid var(--line); scroll-padding: 48px 0 0 var(--emp-width); }
.grid { width: 100%; min-width: max-content; border-collapse: separate; border-spacing: 0; }
.grid th, .grid td { border-bottom: 1px solid #e8efec; border-right: 1px solid #edf2f0; text-align: center; font-size: 12px; height: 44px; min-width: 48px; }
.grid thead th { position: sticky; top: 0; background: #f5faf8; z-index: 2; }
.grid .today { background-color: #e4f6ef; }
.grid thead th.today { color: var(--accent); border-bottom: 2px solid var(--accent); }
.grid .emp-col { position: sticky; left: 0; min-width: var(--emp-width); max-width: var(--emp-width); background: #fff; z-index: 1; text-align: left; padding: 0 5px; border-right-color: #cadbd7; }
.grid thead .emp-col { background: #f5faf8; padding-inline-start: 10px; z-index: 3; }
.grid .total-col { min-width: 72px; padding: 4px 6px; font-weight: 650; color: #335c52; }
.grid td.weekend, .grid th.weekend:not(.today) { background-color: #f3f6f7; }
.cal-name { display: block; color: #b45309; font-size: 10px; line-height: 1.2; }
.cal-name.statutory { color: #dc2626; font-weight: 700; }
.grid td.assigned { background-color: color-mix(in srgb, var(--shift-color) 17%, #fff); }
.grid td.selected { outline: 2px solid var(--accent); outline-offset: -2px; background-color: #d6efe8; }
.employee-cell { display: flex; gap: 3px; align-items: center; }
.employee-name, .heading-button, .date-button { display: block; border: 0; background: transparent; color: inherit; font: inherit; font-weight: 650; padding: 4px; }
.employee-name { flex: 1; min-width: 0; overflow-wrap: anywhere; text-align: left; }
.employee-name small, .heading-button small { display: block; color: var(--quiet); font-weight: 400; font-size: 10px; }
.heading-button { width: 100%; }
.date-cell { padding: 0; }
.date-button { min-width: 100%; min-height: 42px; padding-inline: 6px; user-select: none; }
.date-cell:hover:not(.selected), .heading-button:hover, button.employee-name:hover { background-color: #e6f4f1; }
.date-button:focus-visible, .heading-button:focus-visible, .employee-name:focus-visible, .icon-button:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
.icon-button { display: grid; place-items: center; padding: 0; border: 0; background: transparent; color: var(--accent); border-radius: 5px; }
.icon-button:hover:not(:disabled) { background: var(--accent-soft); }
.order-btns { display: grid; flex: none; }
.order-btns button { width: 21px; height: 19px; }
.order-btns button:disabled { opacity: .27; }
.drag-handle { flex: none; width: 26px; height: 32px; cursor: grab; touch-action: none; user-select: none; }
.row-dragging, .row-dragging .drag-handle { cursor: grabbing; user-select: none; }
.grid .drag-source > * { opacity: .48; }
.grid .drop-before > * { box-shadow: inset 0 3px 0 var(--accent); }
.grid .drop-after > * { box-shadow: inset 0 -3px 0 var(--accent); }
.grid .drop-blocked .emp-col { background: #feecee; }
.cell-shift { font-weight: 700; white-space: nowrap; }
.rest-mark { color: #6f817e; }
.empty-grid { margin: 0; padding: 32px 14px; text-align: center; color: var(--quiet); }
.shift-legend { padding: 9px 14px; display: flex; align-items: center; flex-wrap: wrap; gap: 10px; color: var(--quiet); font-size: 12px; }
.shift-legend span { display: inline-flex; align-items: center; gap: 5px; }
.shift-legend i { width: 8px; height: 8px; border-radius: 50%; background: var(--accent); }
.overlay { position: fixed; inset: 0; z-index: 10; }
.cell-popup { position: fixed; z-index: 11; background: #fff; border: 1px solid #dbe7e4; border-radius: 12px; padding: 12px; box-shadow: 0 8px 24px #19342f26; display: flex; flex-direction: column; gap: 6px; width: min(240px, calc(100vw - 16px)); max-height: min(290px, calc(100dvh - 16px)); overflow: auto; }
.cell-popup p { margin: 0 0 4px; color: #19342f; }
@media (max-width: 600px) {
  .schedule-page { --emp-width: 126px; }
  .schedule-header { padding: 14px; }
  .schedule-filters a { margin-inline-start: 0; }
  .bulk-fields label:not(.bulk-check) { flex: 1 1 120px; }
  .bulk-fields select { width: 100%; }
  .bulk-preview button { width: 100%; }
  .grid th, .grid td { min-width: 42px; }
}
</style>
