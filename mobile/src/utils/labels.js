// 文案与状态映射：照搬 PC 端 frontend/src/views/Leave.vue 的约定。
import { api } from './api.js'

/** 移动端新建申请提供的四种类型（与 PC 端 Leave.vue 一致）。 */
export const TYPE_OPTIONS = [
  { value: 'LEAVE', label: '请假' },
  { value: 'OVERTIME', label: '加班' },
  { value: 'TRIP', label: '出差' },
  { value: 'MAKEUP', label: '补卡' },
]

/** 各类型的子类型：与 PC 端 Leave.vue 的 subTypeOptions 一致。 */
export const SUB_TYPE_OPTIONS = {
  LEAVE: [
    { value: 'ANNUAL', label: '年假' },
    { value: 'SICK', label: '病假' },
    { value: 'PERSONAL', label: '事假' },
    { value: 'OTHER', label: '其他' },
  ],
  OVERTIME: [
    { value: 'WEEKDAY', label: '工作日加班' },
    { value: 'WEEKEND', label: '周末加班' },
    { value: 'HOLIDAY', label: '节假日加班' },
  ],
  TRIP: [
    { value: 'LOCAL', label: '市内出差' },
    { value: 'REMOTE', label: '异地出差' },
  ],
  MAKEUP: [
    { value: 'IN', label: '上班卡' },
    { value: 'OUT', label: '下班卡' },
  ],
}

/** 请假子类型（兼容旧引用，等同 SUB_TYPE_OPTIONS.LEAVE）。 */
export const LEAVE_SUB_TYPES = SUB_TYPE_OPTIONS.LEAVE

/**
 * 自定义假期类型：后端 GET /api/leave-types?enabled=true 返回的列表缓存在这里。
 * null = 还没加载成功；加载失败时保持 null，各处回落静态 SUB_TYPE_OPTIONS.LEAVE，
 * 绝不抛错阻塞页面（后端正在并行开发，接口未就绪时页面仍可用）。
 */
let leaveTypesCache = null

/** 拉取启用的假期类型并缓存；失败静默回落，不抛错。 */
export async function loadLeaveTypes() {
  try {
    const list = await api('/api/leave-types?enabled=true')
    if (Array.isArray(list) && list.length) leaveTypesCache = list
  } catch { /* 保持回落值 */ }
}

/** 当前可用的请假子类型选项：后端列表优先，否则静态 4 项。 */
export const leaveTypeOptions = () =>
  leaveTypesCache
    ? leaveTypesCache.map((t) => ({ value: t.code, label: t.name }))
    : SUB_TYPE_OPTIONS.LEAVE

/** 假期类型 code -> 名称：先查后端缓存，查不到回落静态映射，最后原样返回 code。 */
export const leaveTypeName = (code) =>
  leaveTypesCache?.find((t) => t.code === code)?.name
    || SUB_TYPE_OPTIONS.LEAVE.find((o) => o.value === code)?.label
    || code || '—'

/** 假期类型 code -> 该类型配置的审批流程编码；取不到返回默认 leave-approval。 */
export const leaveTypeFlowCode = (code) =>
  leaveTypesCache?.find((t) => t.code === code)?.flowCode || 'leave-approval'

export const typeLabel = (t) =>
  TYPE_OPTIONS.find((o) => o.value === t)?.label || t || '—'

export const subTypeLabel = (t, s) => {
  // 请假先查后端自定义类型缓存（新类型如调休假/婚假/产假/丧假），查不到再回落静态映射
  if (t === 'LEAVE') return leaveTypeName(s)
  return SUB_TYPE_OPTIONS[t]?.find((o) => o.value === s)?.label || s || '—'
}

// 状态是通用值 PENDING_<节点编码>（流程可在「流程自定义」中调整）；旧版两步流程遗留 PENDING_DEPT/PENDING_HR
export const statusLabel = (r) => {
  if (r.status === 'APPROVED') return '已通过'
  if (r.status === 'REJECTED') return '已驳回'
  if (r.status === 'CANCELLED') return '已撤销'
  if (r.status === 'DRAFT') return '草稿'
  if (r.status === 'PENDING_DEPT') return '待部门审批'
  if (r.status === 'PENDING_HR') return '待人事审批'
  if ((r.status || '').startsWith('PENDING')) return '待' + (r.currentStepName || '审批')
  return r.status
}

/** 状态对应的 uni-tag 颜色：success / danger / warning / default。 */
export const statusTagType = (r) => r.status === 'APPROVED' ? 'success'
  : r.status === 'REJECTED' ? 'danger'
  : (r.status || '').startsWith('PENDING') ? 'warning' : 'default'

/** 状态对应的自定义标签样式类：待审批橙 / 已通过绿 / 已驳回红 / 已撤销灰。 */
export const statusTagClass = (r) => r.status === 'APPROVED' ? 'st-approved'
  : r.status === 'REJECTED' ? 'st-rejected'
  : r.status === 'CANCELLED' ? 'st-cancelled'
  : (r.status || '').startsWith('PENDING') ? 'st-pending' : 'st-default'

export const isPending = (r) => (r.status || '').startsWith('PENDING')

/** 后端返回 "2026-12-11T09:00:00" 这种格式，手机上只显示到分钟。 */
export const fmtDateTime = (s) => (s || '').replace('T', ' ').slice(0, 16)

/** "09:00:00" -> "09:00"（补卡时间用）。 */
export const fmtTime = (s) => (s || '').slice(0, 5)

/**
 * 年月筛选下拉的选项：全部月份 + 最近 12 个月（含当月，由新到旧）。
 * 小程序里没有 HTML <select>，用 picker mode="selector" 实现下拉选择；
 * 再往前的数据用「全部月份」看（或等后续按需扩展）。
 */
export const MONTH_OPTIONS = (() => {
  const opts = [{ value: '', label: '全部月份' }]
  const now = new Date()
  for (let i = 0; i < 12; i++) {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1)
    const v = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
    opts.push({ value: v, label: `${d.getFullYear()}年${d.getMonth() + 1}月` })
  }
  return opts
})()

export const monthLabel = (m) => MONTH_OPTIONS.find((o) => o.value === m)?.label || '全部月份'
