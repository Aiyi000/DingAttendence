<template>
  <view class="page">
    <view class="page-head">
      <text class="page-title">待我审批</text>
      <text class="page-sub">需要你处理的申请单</text>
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
      <text class="empty-title">暂无待审批</text>
      <text class="empty-sub">有新的申请需要你审批时，会显示在这里</text>
    </view>

    <view v-for="r in records" :key="r.id" class="card item" @click="goDetail(r.id)">
      <view class="row">
        <text class="type-chip">{{ typeLabel(r.type) }} · {{ subTypeLabel(r.type, r.subType) }}</text>
        <text class="status-tag" :class="statusTagClass(r)">{{ statusLabel(r) }}</text>
      </view>
      <text class="applicant">申请人：{{ r.applicantName || '—' }} · {{ r.deptName || '' }}</text>
      <view class="item-time">
        <text v-if="r.type === 'MAKEUP'" class="time-text">补卡 {{ r.makeupDate || '—' }}</text>
        <text v-else class="time-text">{{ fmtDateTime(r.startTime) }} 至 {{ fmtDateTime(r.endTime) }}</text>
        <text v-if="r.type === 'MAKEUP'" class="hours">{{ subTypeLabel(r.type, r.subType) }} {{ fmtTime(r.punchTime) }}</text>
        <text v-else class="hours">{{ r.durationHours }} 小时</text>
      </view>
      <text class="reason">{{ r.reason || '—' }}</text>
      <view class="item-foot">
        <text class="muted">当前环节：{{ r.currentStepName || '待审批' }}</text>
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
import { api } from '../../utils/api.js'
import { typeLabel, subTypeLabel, statusLabel, statusTagClass, fmtDateTime, fmtTime, MONTH_OPTIONS, monthLabel } from '../../utils/labels.js'

const records = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const loading = ref(false)
const loadingMore = ref(false)
const finished = ref(false)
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
    // 与 PC 端 Leave.vue 一致：GET /api/approvals?scope=pending&page&size；
    // month（YYYY-MM）按申请起止月份筛选，空表示全部月份
    const monthParam = month.value ? `&month=${month.value}` : ''
    const res = await api(`/api/approvals?scope=pending&page=${page.value}&size=${size}${monthParam}`)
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

function goDetail(id) { uni.navigateTo({ url: `/pages/detail/index?id=${id}&from=pending` }) }

onShow(() => loadList(true))
onPullDownRefresh(() => loadList(true))
</script>

<style scoped>
/* 年月筛选条 */
.filter-bar { display: flex; margin: 0 24rpx 24rpx; }
.filter-picker { flex: 1; }
.filter-box { background: #f8fafc; border: 2rpx solid #e2e8f0; border-radius: 12rpx; padding: 20rpx 24rpx; font-size: 30rpx; color: #1f2937; text-align: center; }
.item { display: flex; flex-direction: column; }
.row { display: flex; justify-content: space-between; align-items: center; }
.applicant { font-size: 30rpx; font-weight: bold; color: #1f2937; margin-top: 16rpx; }
.item-time { display: flex; justify-content: space-between; align-items: baseline; margin: 12rpx 0 8rpx; }
.time-text { font-size: 30rpx; color: #1f2937; }
.hours { font-size: 30rpx; font-weight: bold; color: #0f766e; }
.reason { font-size: 30rpx; line-height: 1.6; color: #374151; }
.item-foot { display: flex; justify-content: space-between; border-top: 2rpx solid #f1f5f9; padding-top: 16rpx; margin-top: 16rpx; }
.more { text-align: center; padding: 24rpx; }
</style>
