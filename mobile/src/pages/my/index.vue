<template>
  <view class="page">
    <view class="page-head">
      <text class="page-title">我的申请</text>
      <text class="page-sub">查看我提交过的申请单</text>
    </view>

    <view class="topbar">
      <button class="primary-btn flex1" @click="goApply">＋ 新建申请</button>
      <button class="plain-btn" @click="goPending">待我审批</button>
      <button v-if="canManageSchedule" class="plain-btn" @click="goSchedule">部门排班</button>
    </view>

    <!-- 年月筛选：下拉选择（全部月份 + 最近 12 个月），选了月份后只显示该月起止的申请 -->
    <view class="filter-bar">
      <picker mode="selector" :range="monthLabels" :value="monthIdx" @change="onMonthSelect" class="filter-picker">
        <view class="filter-box">{{ monthLabel(month) }} ▾</view>
      </picker>
    </view>

    <view v-if="loading && records.length === 0" class="loading-box">
      <view class="spinner"></view>
      <text class="muted">加载中…</text>
    </view>

    <view v-else-if="!loading && records.length === 0" class="card empty-state">
      <view class="empty-icon">
        <view class="doc"><view class="doc-line"></view><view class="doc-line short"></view></view>
      </view>
      <text class="empty-title">暂无申请</text>
      <text class="empty-sub">点击上方“新建申请”提交第一张申请单</text>
    </view>

    <view v-for="r in records" :key="r.id" class="card item" @click="goDetail(r.id)">
      <view class="row">
        <text class="type-chip">{{ typeLabel(r.type) }} · {{ subTypeLabel(r.type, r.subType) }}</text>
        <text class="status-tag" :class="statusTagClass(r)">{{ statusLabel(r) }}</text>
      </view>
      <view class="item-time">
        <text v-if="r.type === 'MAKEUP'" class="time-text">补卡 {{ r.makeupDate || '—' }}</text>
        <text v-else class="time-text">{{ fmtDateTime(r.startTime) }} 至 {{ fmtDateTime(r.endTime) }}</text>
        <text v-if="r.type === 'MAKEUP'" class="hours">{{ subTypeLabel(r.type, r.subType) }} {{ fmtTime(r.punchTime) }}</text>
        <text v-else class="hours">{{ r.durationHours }} 小时</text>
      </view>
      <text class="reason">{{ r.reason || '—' }}</text>
      <view class="item-foot">
        <text class="muted">当前环节：{{ isPending(r) ? (r.currentStepName || '待审批') : '—' }}</text>
        <text class="muted">提交于 {{ fmtDateTime(r.createdAt) }}</text>
      </view>
    </view>

    <view v-if="records.length > 0" class="more">
      <button v-if="!finished" class="plain-btn" :disabled="loadingMore" :loading="loadingMore" @click="loadMore">加载更多</button>
      <text v-else class="muted">已全部加载（共 {{ total }} 条）</text>
    </view>
  </view>
</template>

<script setup>
import { ref, computed } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { api, getUser } from '../../utils/api.js'
import { typeLabel, subTypeLabel, statusLabel, statusTagClass, isPending, fmtDateTime, fmtTime, MONTH_OPTIONS, monthLabel } from '../../utils/labels.js'

const records = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const loading = ref(false)
const loadingMore = ref(false)
const finished = ref(false)
// 部门排班入口：只给部门负责人与管理员（与排班页的准入一致；人事只读排班，不进移动端排班）
const canManageSchedule = computed(() => ['DEPT_MANAGER', 'ADMIN'].includes(getUser()?.role))
// 年月筛选：'' 表示全部月份；月份按申请的起止月份算（补卡按补卡月份）
const month = ref('')
const monthLabels = MONTH_OPTIONS.map((o) => o.label)
const monthIdx = computed(() => Math.max(0, MONTH_OPTIONS.findIndex((o) => o.value === month.value)))

function onMonthSelect(e) { month.value = MONTH_OPTIONS[Number(e.detail.value)].value; loadList(true) }

async function loadList(reset) {
  if (reset) { page.value = 1; finished.value = false }
  const isMore = !reset && page.value > 1
  if (isMore) loadingMore.value = true
  else loading.value = true
  try {
    // 与 PC 端 Leave.vue 一致：GET /api/approvals?scope=mine&page&size，返回 { records, total }；
    // month（YYYY-MM）按申请起止月份筛选，空表示全部月份
    const monthParam = month.value ? `&month=${month.value}` : ''
    const res = await api(`/api/approvals?scope=mine&page=${page.value}&size=${size}${monthParam}`)
    const list = res.records || []
    records.value = reset ? list : records.value.concat(list)
    total.value = res.total || 0
    if (records.value.length >= total.value || list.length < size) finished.value = true
  } catch (e) {
    uni.showToast({ title: '加载失败：' + e.message, icon: 'none' })
  } finally {
    loading.value = false
    loadingMore.value = false
    uni.stopPullDownRefresh()
  }
}

function loadMore() {
  if (finished.value || loadingMore.value) return
  page.value += 1
  loadList(false)
}

function goApply() { uni.navigateTo({ url: '/pages/apply/index' }) }
function goPending() { uni.navigateTo({ url: '/pages/pending/index' }) }
function goSchedule() { uni.navigateTo({ url: '/pages/schedule/index' }) }
function goDetail(id) { uni.navigateTo({ url: `/pages/detail/index?id=${id}` }) }

onShow(() => loadList(true))
onPullDownRefresh(() => loadList(true))
</script>

<style scoped>
.topbar { display: flex; margin: 24rpx; }
/* 年月筛选条 */
.filter-bar { display: flex; margin: 0 24rpx 24rpx; }
.filter-picker { flex: 1; }
.filter-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 20rpx 24rpx; font-size: 30rpx; color: #1f2937; text-align: center; }
.topbar .flex1 { flex: 1; margin-right: 20rpx; }
.item { display: flex; flex-direction: column; }
.row { display: flex; justify-content: space-between; align-items: center; }
.item-time { display: flex; justify-content: space-between; align-items: baseline; margin: 16rpx 0 8rpx; }
.time-text { font-size: 30rpx; color: #1f2937; }
.hours { font-size: 30rpx; font-weight: bold; color: #0f766e; }
.reason { font-size: 30rpx; line-height: 1.6; color: #374151; }
.item-foot { display: flex; justify-content: space-between; border-top: 2rpx solid #f1f5f9; padding-top: 16rpx; margin-top: 16rpx; }
.more { text-align: center; padding: 24rpx; }
</style>
