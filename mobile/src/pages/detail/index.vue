<template>
  <view class="page">
    <view class="page-head">
      <text class="page-title">审批详情</text>
      <text class="page-sub">申请的完整信息与审批进度</text>
    </view>

    <view v-if="loading" class="loading-box">
      <view class="spinner"></view>
      <text class="muted">加载中…</text>
    </view>

    <template v-else-if="record">
      <view class="card">
        <view class="row">
          <text class="type-chip">{{ typeLabel(record.type) }} · {{ subTypeLabel(record.type, record.subType) }}</text>
          <text class="status-tag" :class="statusTagClass(record)">{{ statusLabel(record) }}</text>
        </view>
        <view class="kv"><text class="k">申请人</text><text class="v">{{ record.applicantName || '—' }}</text></view>
        <view class="kv"><text class="k">部门</text><text class="v">{{ record.deptName || '—' }}</text></view>
        <view class="kv"><text class="k">申请类型</text><text class="v">{{ typeLabel(record.type) }} · {{ subTypeLabel(record.type, record.subType) }}</text></view>
        <template v-if="record.type === 'MAKEUP'">
          <view class="kv"><text class="k">补卡日期</text><text class="v">{{ record.makeupDate || '—' }}</text></view>
          <view class="kv"><text class="k">打卡时间</text><text class="v">{{ fmtTime(record.punchTime) || '—' }}</text></view>
        </template>
        <template v-else>
          <view class="kv"><text class="k">起止时间</text><text class="v">{{ fmtDateTime(record.startTime) }} 至 {{ fmtDateTime(record.endTime) }}</text></view>
          <view class="kv"><text class="k">时长</text><text class="v">{{ record.durationHours }} 小时</text></view>
        </template>
        <view class="kv"><text class="k">申请原因</text><text class="v">{{ record.reason || '—' }}</text></view>
        <view class="kv"><text class="k">提交时间</text><text class="v">{{ fmtDateTime(record.createdAt) }}</text></view>
        <view class="kv"><text class="k">当前环节</text><text class="v">{{ isPending(record) ? (record.currentStepName || '待审批') : '已结束' }}</text></view>
        <view v-if="currentTask" class="kv"><text class="k">待办节点</text><text class="v">{{ currentTask.nodeName }}（办理人：{{ handlerNames }}）</text></view>
      </view>

      <!-- 加班转换：只有加班单且后端有转换记录时才显示，无记录不显示 -->
      <view v-if="conversion" class="card">
        <text class="section-title">加班转换</text>
        <text class="conv-text">{{ conversionText }}</text>
        <view v-if="conversion.decidedAt" class="kv"><text class="k">处理时间</text><text class="v">{{ fmtDateTime(conversion.decidedAt) }}</text></view>
      </view>

      <view v-if="history.length" class="card">
        <text class="section-title">审批时间线</text>        <view class="timeline">
          <view v-for="(h, i) in history" :key="i" class="timeline-item">
            <view class="tl-rail">
              <view class="tl-dot"></view>
              <view v-if="i < history.length - 1" class="tl-line"></view>
            </view>
            <view class="tl-content" :class="{ last: i === history.length - 1 }">
              <view class="tl-head">
                <text class="tl-node">{{ h.nodeName || '审批' }}</text>
                <text class="tl-time">{{ h.decidedAt || '' }}</text>
              </view>
              <text class="tl-body">{{ h.approverName }}：{{ h.decision }}</text>
              <text v-if="h.comment" class="muted">{{ h.comment }}</text>
            </view>
          </view>
        </view>
      </view>

      <view v-if="comments.length" class="card">
        <text class="section-title">评论</text>
        <view v-for="c in comments" :key="c.id" class="comment-item">
          <text class="comment-body">{{ c.operatorName }}：{{ c.comment }}</text>
          <text class="muted">{{ c.createdAt || '' }}</text>
        </view>
      </view>

      <!-- 只有从“待我审批”进来、且单子还在待审批时，才显示通过 / 驳回（与 PC 端 Leave.vue 的待审批页逻辑一致） -->
      <view v-if="canAct" class="card">
        <text class="field-label">审批意见</text>
        <textarea class="textarea-box" v-model="comment" placeholder="驳回时必填，写给申请人的意见；通过时可选" maxlength="500" />
        <view class="action-row">
          <button class="danger-outline-btn flex1" :disabled="acting" :loading="acting && actionMode === 'reject'" @click="doAction('reject')">驳回</button>
          <button class="primary-btn flex1" :disabled="acting" :loading="acting && actionMode === 'approve'" @click="doAction('approve')">通过</button>
        </view>
      </view>
      <view v-else-if="record && !isPending(record)" class="card">
        <text class="muted">该申请已结束（{{ statusLabel(record) }}）。</text>
      </view>
    </template>
  </view>
</template>

<script setup>
import { ref, computed } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { api } from '../../utils/api.js'
import { typeLabel, subTypeLabel, statusLabel, statusTagClass, isPending, fmtDateTime, fmtTime } from '../../utils/labels.js'

const id = ref(null)
const from = ref('')
const loading = ref(true)
const record = ref(null)
const history = ref([])
const currentTasks = ref([])
const comments = ref([])
const comment = ref('')
const acting = ref(false)
const actionMode = ref('')

const currentTask = computed(() => currentTasks.value[0] || null)
const handlerNames = computed(() =>
  (currentTask.value?.handlers || []).map((h) => h.name).join('、') || '无（待自动处理或转交）')

// 加班转换记录（GET /api/overtime-conversions/by-approval/{id}）：null = 无记录，不显示卡片
const conversion = ref(null)
const conversionText = computed(() => {
  const c = conversion.value
  if (!c) return ''
  if (c.mode === 'PENDING') return '待处理：由人事或部门负责人选择转调休或转工时'
  if (c.mode === 'COMP_OFF') return `已转调休 ${c.compOffHours ?? '—'} 小时${c.expiresAt ? `（有效期至 ${(c.expiresAt || '').slice(0, 10)}）` : ''}`
  if (c.mode === 'WORK_HOURS') return `已转工时 ${c.workHours ?? '—'} 小时（计入月度实际工时）`
  if (c.mode === 'SPLIT') return `拆分：调休 ${c.compOffHours ?? '—'} 小时 + 工时 ${c.workHours ?? '—'} 小时`
  return ''
})
// 只有从待我审批进来、且单子还在待审批时才可操作
const canAct = computed(() => from.value === 'pending' && record.value && isPending(record.value))

onLoad((options) => {
  id.value = options.id
  from.value = options.from || ''
  loadDetail()
})

async function loadDetail() {
  loading.value = true
  try {
    // 与 PC 端一致：GET /api/approvals/{id} 返回 { approval, history, currentTasks, comments, ... }
    const res = await api(`/api/approvals/${id.value}`)
    record.value = res.approval || res
    history.value = res.history || []
    currentTasks.value = res.currentTasks || []
    comments.value = res.comments || []
    // 加班单才查转换记录；无记录后端返回 null，不按 404 处理，失败也不阻塞详情页
    if (record.value.type === 'OVERTIME') {
      try { conversion.value = await api(`/api/overtime-conversions/by-approval/${id.value}`) } catch { conversion.value = null }
    }
  } catch (e) {
    uni.showToast({ title: '加载失败：' + e.message, icon: 'none' })
  } finally {
    loading.value = false
  }
}

async function doAction(mode) {
  // 与 PC 端 commentRequired 逻辑一致：驳回默认必填意见，通过默认可选
  if (mode === 'reject' && !comment.value.trim()) {
    uni.showToast({ title: '请填写审批意见', icon: 'none' })
    return
  }
  actionMode.value = mode
  acting.value = true
  try {
    const body = { comment: comment.value.trim() }
    const taskId = record.value.taskId || currentTask.value?.taskId
    if (taskId) body.taskId = taskId
    // 与 PC 端一致：POST /api/approvals/{id}/approve 或 /reject
    await api(`/api/approvals/${id.value}/${mode}`, { method: 'POST', body })
    uni.showToast({ title: mode === 'approve' ? '已通过' : '已驳回', icon: 'success' })
    uni.navigateBack()
  } catch (e) {
    uni.showToast({ title: '操作失败：' + e.message, icon: 'none' })
  } finally {
    acting.value = false
    actionMode.value = ''
  }
}
</script>

<style scoped>
.row { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8rpx; }
/* 键值行 */
.kv { display: flex; padding: 14rpx 0; border-bottom: 2rpx solid #f8fafc; font-size: 30rpx; line-height: 1.6; }
.kv:last-child { border-bottom: none; }
.k { color: #6b7280; min-width: 150rpx; font-size: 28rpx; }
.v { flex: 1; color: #1f2937; }
/* 时间线：竖线 + 圆点（真实 view 实现，不依赖伪元素） */
.timeline { padding-top: 8rpx; }
.timeline-item { display: flex; }
.tl-rail { width: 32rpx; display: flex; flex-direction: column; align-items: center; flex-shrink: 0; }
.tl-dot { width: 16rpx; height: 16rpx; border-radius: 50%; background: #0f766e; border: 4rpx solid #ccfbf1; margin-top: 8rpx; flex-shrink: 0; }
.tl-line { flex: 1; width: 2rpx; background: #e2e8f0; margin-top: 6rpx; min-height: 40rpx; }
.tl-content { flex: 1; padding-bottom: 32rpx; }
.tl-content.last { padding-bottom: 0; }
.tl-head { display: flex; justify-content: space-between; align-items: baseline; }
.tl-node { font-size: 30rpx; font-weight: bold; color: #111827; }
.tl-time { font-size: 26rpx; color: #94a3b8; }
.tl-body { display: block; font-size: 30rpx; color: #374151; margin-top: 8rpx; line-height: 1.6; }
.comment-item { display: flex; flex-direction: column; padding: 16rpx 0; border-bottom: 2rpx solid #f8fafc; }
.comment-item:last-child { border-bottom: none; }
.comment-body { font-size: 30rpx; line-height: 1.6; margin-bottom: 6rpx; }
/* 加班转换卡片文案 */
.conv-text { display: block; font-size: 30rpx; color: #115e59; line-height: 1.6; padding: 8rpx 0; }
.field-label { display: block; font-size: 28rpx; font-weight: bold; margin-bottom: 14rpx; }
.textarea-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 22rpx 24rpx; font-size: 32rpx; width: 100%; height: 200rpx; box-sizing: border-box; }
.action-row { display: flex; margin-top: 28rpx; }
.action-row .danger-outline-btn { margin-right: 20rpx; }
.flex1 { flex: 1; }
</style>
