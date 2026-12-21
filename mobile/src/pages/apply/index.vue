<template>
  <view class="page apply-page">
    <view class="page-head">
      <text class="page-title">新建申请</text>
      <text class="page-sub">填写申请信息，提交后进入审批流程</text>
    </view>

    <view class="card">
      <text class="field-label">申请类型</text>
      <view class="seg">
        <view v-for="(t, i) in TYPE_OPTIONS" :key="t.value" class="seg-item" :class="{ active: typeIdx === i }" @click="selectType(i)">
          <text class="seg-text" :class="{ active: typeIdx === i }">{{ t.label }}</text>
        </view>
      </view>

      <text class="field-label">{{ subTypeTitle }}</text>
      <!-- 加班子类型由后端按节假日历自动判定，这里只读展示判定结果 -->
      <view v-if="type === 'OVERTIME'" class="hint-card">
        <text class="hint-text">系统判定：{{ overtimeJudged.label }}（按开始日期查节假日历，后端为准）</text>
      </view>
      <view v-else class="seg">
        <view v-for="(t, i) in subTypes" :key="t.value" class="seg-item" :class="{ active: subTypeIdx === i }" @click="selectSubType(i)">
          <text class="seg-text" :class="{ active: subTypeIdx === i }">{{ t.label }}</text>
        </view>
      </view>

      <!-- 请假 / 出差：起止时间 + 时长 -->
      <template v-if="type !== 'MAKEUP'">
        <text class="field-label">开始时间</text>
        <view class="dt-row">
          <picker mode="date" :value="startDate" @change="onStartDateChange" class="dt-picker">
            <view class="picker-box">{{ startDate }} ▾</view>
          </picker>
          <picker mode="time" :value="startTime" @change="onStartTimeChange" class="dt-picker time">
            <view class="picker-box">{{ startTime }} ▾</view>
          </picker>
        </view>

        <text class="field-label">结束时间</text>
        <view class="dt-row">
          <picker mode="date" :value="endDate" @change="onEndDateChange" class="dt-picker">
            <view class="picker-box">{{ endDate }} ▾</view>
          </picker>
          <picker mode="time" :value="endTime" @change="onEndTimeChange" class="dt-picker time">
            <view class="picker-box">{{ endTime }} ▾</view>
          </picker>
        </view>

        <text class="field-label">{{ type === 'TRIP' ? '出差时长' : type === 'OVERTIME' ? '加班时长' : '请假时长' }}</text>
        <view class="duration-card">
          <view class="duration-num">
            <input class="duration-input" type="digit" v-model="durationHours" />
            <text class="duration-unit">小时</text>
          </view>
          <text class="muted">根据起止时间自动计算，也可直接修改数字</text>
        </view>

        <!-- 加班转换提示：按本组/流程的有效策略显示预计转换方式，接口失败不显示 -->
        <view v-if="type === 'OVERTIME' && overtimeHint" class="hint-card">
          <text class="hint-text">{{ overtimeHint }}</text>
        </view>
      </template>

      <!-- 补卡：补卡日期 + 打卡时间（后端仍要求起止时间，这里用补卡时间自动填充） -->
      <template v-else>
        <text class="field-label">补卡日期</text>
        <picker mode="date" :value="makeupDate" @change="onMakeupDateChange">
          <view class="picker-box">{{ makeupDate }} ▾</view>
        </picker>

        <text class="field-label">打卡时间</text>
        <picker mode="time" :value="punchTime" @change="onPunchTimeChange">
          <view class="picker-box">{{ punchTime }} ▾</view>
        </picker>
      </template>

      <!-- 发起人自选节点：流程里配了才显示，没配就不显示（与 PC 端 Leave.vue 一致） -->
      <template v-if="Object.keys(selfSelectNodes).length">
        <text class="field-label">{{ selfSelectLabel }}</text>
        <picker :value="selfSelectedIdx" :range="selectUserLabels" @change="onSelfSelectChange">
          <view class="picker-box">{{ selectUserLabels[selfSelectedIdx] || '请选择办理人' }} ▾</view>
        </picker>
      </template>

      <text class="field-label">{{ reasonLabel }}</text>
      <textarea class="textarea-box" v-model="reason" :placeholder="reasonPlaceholder" maxlength="500" />
    </view>

    <view class="bottom-spacer"></view>
    <view class="bottom-bar">
      <button class="primary-btn flex1" :disabled="submitting" :loading="submitting" @click="submit">提交申请</button>
    </view>
  </view>
</template>

<script setup>
import { ref, computed } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { api, today } from '../../utils/api.js'
import { TYPE_OPTIONS, SUB_TYPE_OPTIONS, loadLeaveTypes, leaveTypeOptions, leaveTypeFlowCode } from '../../utils/labels.js'

// 字段约定照搬 PC 端 Leave.vue：type + subType + 起止时间 + 时长 + 原因；
// 补卡额外带 makeupDate（YYYY-MM-DD）+ punchTime（HH:mm:ss），流程编码按类型取
// leave-approval / overtime-approval / trip-approval / makeup-approval。
const FLOW_CODE_OF_TYPE = { LEAVE: 'leave-approval', OVERTIME: 'overtime-approval', TRIP: 'trip-approval', MAKEUP: 'makeup-approval' }
const typeIdx = ref(0)
const type = computed(() => TYPE_OPTIONS[typeIdx.value].value)
// 请假子类型用后端自定义假期类型列表（加载失败回落静态 4 项）；其他类型用静态选项
const leaveOptions = ref(SUB_TYPE_OPTIONS.LEAVE)
const subTypes = computed(() => type.value === 'LEAVE' ? leaveOptions.value : SUB_TYPE_OPTIONS[type.value])
/** 当前类型的流程编码：请假按选中的假期子类型取其配置的 flowCode，其他类型按固定映射。 */
const flowCodeOfCurrent = () =>
  type.value === 'LEAVE'
    ? leaveTypeFlowCode(subTypes.value[subTypeIdx.value]?.value)
    : FLOW_CODE_OF_TYPE[type.value]
const subTypeTitle = computed(() => ({ LEAVE: '请假类型', OVERTIME: '加班类型', TRIP: '出差类型', MAKEUP: '补卡类型' }[type.value]))
const reasonLabel = computed(() => ({ LEAVE: '申请原因', OVERTIME: '加班原因', TRIP: '出差事由', MAKEUP: '补卡原因' }[type.value]))
const reasonPlaceholder = computed(() => type.value === 'TRIP' ? '请填写出差事由' : type.value === 'MAKEUP' ? '请填写补卡原因' : type.value === 'OVERTIME' ? '请填写加班原因' : '请填写申请原因')

const subTypeIdx = ref(0)
const startDate = ref(today())
const startTime = ref('09:00')
const endDate = ref(today())
const endTime = ref('18:00')
const durationHours = ref('8')
const makeupDate = ref(today())
const punchTime = ref('09:00')
const reason = ref('')
const submitting = ref(false)

// 加班子类型判定（与后端 WorkCalendarService 同口径）：法定日本日 HOLIDAY / 休息日 WEEKEND / 工作日 WEEKDAY
const overtimeCalendar = ref({})
const overtimeJudged = computed(() => {
  const date = startDate.value
  const ex = overtimeCalendar.value[date]
  if (ex?.statutory) return { value: 'HOLIDAY', label: `节假日加班（${ex.name}）` }
  const rest = ex ? ex.dayType !== 'ADJUSTED_WORKDAY'
    : [0, 6].includes(new Date(date + 'T00:00:00').getDay())
  if (rest) return { value: 'WEEKEND', label: ex ? `休息日加班（${ex.name}）` : '周末加班' }
  return { value: 'WEEKDAY', label: ex ? '工作日加班（调休上班）' : '工作日加班' }
})
async function loadOvertimeCalendar() {
  const [y, m] = startDate.value.slice(0, 7).split('-').map(Number)
  try { overtimeCalendar.value = await api(`/api/work-calendar?year=${y}&month=${m}`) }
  catch { overtimeCalendar.value = {} }
}

// 加班转换策略（GET /api/overtime-policies/effective）：null = 未加载或接口失败，不显示提示卡片
const overtimePolicy = ref(null)
const overtimeHint = computed(() => {
  const p = overtimePolicy.value
  if (!p || !p.mode) return ''
  const prefix = p.source === 'FLOW_OVERRIDE' ? '流程已指定：' : ''
  if (p.mode === 'AUTO_COMP_OFF') {
    // 倍率按系统判定的加班子类型取：工作日 / 周末 / 节假日
    const ratio = { WEEKDAY: p.ratioWeekday, WEEKEND: p.ratioWeekend, HOLIDAY: p.ratioHoliday }[overtimeJudged.value.value]
    const subLabel = overtimeJudged.value.label
    return `${prefix}本组加班默认：自动转调休${ratio ? `（${subLabel} ${ratio} 倍）` : ''}`
  }
  if (p.mode === 'AUTO_WORK_HOURS') return `${prefix}本组加班默认：自动转工时`
  return `${prefix}本组加班默认：需人工选择（由人事或部门负责人处理）`
})

async function loadOvertimePolicy() {
  if (overtimePolicy.value) return
  try { overtimePolicy.value = await api('/api/overtime-policies/effective') } catch { overtimePolicy.value = null }
}

// 发起人自选节点（按当前类型取流程编码，与 PC 端 flowCodeOfType 一致）
const selfSelectNodes = ref({})
const selfSelectLabel = computed(() => Object.values(selfSelectNodes.value)[0] || '')
const selfSelectCode = computed(() => Object.keys(selfSelectNodes.value)[0] || '')
const selectUsers = ref([])
const selectUserLabels = computed(() =>
  selectUsers.value.map((u) => (u.displayName || u.username) + (u.department ? `（${u.department}）` : '')))
const selfSelectedIdx = ref(0)

onLoad(() => {
  calcDuration()
})

onShow(async () => {
  // 每次进入页面刷新假期类型列表（管理员可能刚新增类型），失败回落静态项
  await loadLeaveTypes()
  leaveOptions.value = leaveTypeOptions()
  if (subTypeIdx.value >= leaveOptions.value.length) subTypeIdx.value = 0
  loadSelfSelect()
  if (type.value === 'OVERTIME') { loadOvertimePolicy(); loadOvertimeCalendar() }
})

async function loadSelfSelect() {
  try {
    selfSelectNodes.value = await api(`/api/flows/${flowCodeOfCurrent()}/self-select-nodes`)
    selfSelectedIdx.value = 0
    if (Object.keys(selfSelectNodes.value).length) {
      selectUsers.value = await api('/api/users/select')
    }
  } catch { selfSelectNodes.value = {} }
}

function selectType(i) {
  if (typeIdx.value === i) return
  typeIdx.value = i
  subTypeIdx.value = 0
  if (type.value === 'OVERTIME') { loadOvertimePolicy(); loadOvertimeCalendar() }
  loadSelfSelect()
}
function selectSubType(i) {
  subTypeIdx.value = i
  // 请假换子类型可能换流程编码，需重新拉自选节点
  if (type.value === 'LEAVE') loadSelfSelect()
}
function onStartDateChange(e) { startDate.value = e.detail.value; calcDuration(); loadOvertimeCalendar() }
function onStartTimeChange(e) { startTime.value = e.detail.value; calcDuration() }
function onEndDateChange(e) { endDate.value = e.detail.value; calcDuration() }
function onEndTimeChange(e) { endTime.value = e.detail.value; calcDuration() }
function onMakeupDateChange(e) { makeupDate.value = e.detail.value }
function onPunchTimeChange(e) { punchTime.value = e.detail.value }
function onSelfSelectChange(e) { selfSelectedIdx.value = Number(e.detail.value) }

/** 起止时间变化时自动按时长算小时（保留 1 位小数），与 PC 端 onRangeChange 同款算法。 */
function calcDuration() {
  const s = new Date(`${startDate.value}T${startTime.value}:00`)
  const e = new Date(`${endDate.value}T${endTime.value}:00`)
  const hours = (e - s) / 3600000
  durationHours.value = String(Math.max(0, Math.round(hours * 10) / 10))
}

async function submit() {
  if (!reason.value.trim()) { uni.showToast({ title: '请填写' + reasonLabel.value, icon: 'none' }); return }
  if (type.value === 'MAKEUP' && (!makeupDate.value || !punchTime.value)) {
    uni.showToast({ title: '补卡需填写补卡日期和打卡时间', icon: 'none' }); return
  }
  if (Object.keys(selfSelectNodes.value).length && !selectUsers.value[selfSelectedIdx.value]) {
    uni.showToast({ title: `请为「${selfSelectLabel.value}」选择办理人`, icon: 'none' }); return
  }
  const body = {
    type: type.value,
    subType: type.value === 'OVERTIME' ? overtimeJudged.value.value : subTypes.value[subTypeIdx.value].value,
    reason: reason.value.trim(),
  }
  if (type.value === 'MAKEUP') {
    // 后端 submit 要求起止时间非空且结束不早于开始：补卡用补卡时间同时充当起止，时长为 0；
    // 审批通过后监听器按 makeupDate + punchTime 写回当天打卡记录，与 PC 端行为一致。
    body.startTime = `${makeupDate.value}T${punchTime.value}:00`
    body.endTime = body.startTime
    body.durationHours = 0
    body.makeupDate = makeupDate.value
    body.punchTime = `${punchTime.value}:00`
  } else {
    body.startTime = `${startDate.value}T${startTime.value}:00`
    body.endTime = `${endDate.value}T${endTime.value}:00`
    body.durationHours = Number(durationHours.value) || 0
  }
  if (Object.keys(selfSelectNodes.value).length) {
    body.selectedApprovers = { [selfSelectCode.value]: selectUsers.value[selfSelectedIdx.value].id }
  }
  submitting.value = true
  try {
    // 与 PC 端 Leave.vue 一致：POST /api/approvals
    await api('/api/approvals', { method: 'POST', body })
    uni.showToast({ title: '申请已提交', icon: 'success' })
    uni.navigateBack()
  } catch (e) {
    uni.showToast({ title: '提交失败：' + e.message, icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.field-label { display: block; font-size: 28rpx; font-weight: bold; color: #111827; margin: 32rpx 0 14rpx; }
.field-label:first-child { margin-top: 0; }
/* 申请类型 / 子类型：横向分段选择器 */
.seg { display: flex; background: #f1f5f9; border-radius: 16rpx; padding: 8rpx; }
.seg-item { flex: 1; height: 72rpx; display: flex; align-items: center; justify-content: center; border-radius: 12rpx; }
.seg-item.active { background: #0f766e; box-shadow: 0 4rpx 12rpx rgba(15, 118, 110, 0.25); }
.seg-text { font-size: 30rpx; color: #475569; }
.seg-text.active { color: #ffffff; font-weight: bold; }
/* 日期 + 时间并排 */
.dt-row { display: flex; }
.dt-picker { flex: 1; }
.dt-picker.time { margin-left: 20rpx; }
.picker-box, .input-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 22rpx 24rpx; font-size: 32rpx; }
.picker-box { text-align: center; }
/* 时长汇总卡：大号数字 + 小时单位 */
.duration-card { background: #f0fdfa; border: 2rpx solid #ccfbf1; border-radius: 16rpx; padding: 28rpx; display: flex; flex-direction: column; align-items: center; }
.duration-num { display: flex; align-items: baseline; }
.duration-input { font-size: 64rpx; font-weight: bold; color: #0f766e; text-align: center; min-width: 140rpx; height: 88rpx; line-height: 88rpx; }
.duration-unit { font-size: 32rpx; color: #0f766e; margin-left: 8rpx; }
/* 加班转换提示卡：与时长卡同款青色底 */
.hint-card { background: #f0fdfa; border: 2rpx solid #ccfbf1; border-radius: 16rpx; padding: 24rpx 28rpx; margin-top: 20rpx; }
.hint-text { font-size: 28rpx; color: #115e59; line-height: 1.6; }
.textarea-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 22rpx 24rpx; font-size: 32rpx; width: 100%; height: 200rpx; box-sizing: border-box; }
/* 底部固定提交栏（留出安全区） */
.bottom-spacer { height: 150rpx; }
.bottom-bar { position: fixed; left: 0; right: 0; bottom: 0; background: #ffffff; padding: 20rpx 24rpx 32rpx; padding-bottom: calc(32rpx + env(safe-area-inset-bottom)); box-shadow: 0 -4rpx 24rpx rgba(15, 23, 42, 0.08); display: flex; }
.flex1 { flex: 1; }
</style>
