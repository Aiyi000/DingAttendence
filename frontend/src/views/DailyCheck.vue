<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api, today } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
const date = ref(today())
const yesterday = () => today(-1)
const range = ref([yesterday(), yesterday()])
const dept = ref('')
const departments = ref([])
const syncing = ref(false)
const syncResult = ref(null)
const syncRuns = ref([])
const results = ref([])
async function run() {
  try {
    results.value = await api(`/api/check/run?date=${date.value}`, { method: 'POST' })
    ElMessage.success(`已核对 ${results.value.length} 人，正常 ${results.value.filter(r => r.status === 'NORMAL').length} 人，异常 ${results.value.filter(r => r.status === 'ABNORMAL').length} 人`)
  } catch (e) { ElMessage.error('核对失败：' + e.message) }
}
async function syncDingTalk() {
  syncing.value = true
  syncResult.value = null
  try {
    const q = new URLSearchParams({ start: range.value[0], end: range.value[1] })
    if (dept.value) q.set('dept', dept.value)
    const res = await api(`/api/dingtalk/sync-attendance?${q.toString()}`, { method: 'POST' })
    syncResult.value = res
    if (res.status === 'SUCCESS') {
      ElMessage.success(`同步完成：${res.totalUsers} 人，新增 ${res.newRecords} 条、更新 ${res.updatedRecords} 条打卡记录${res.skippedUsers ? `，${res.skippedUsers} 人无有效打卡已跳过` : ''}。同步后请点“运行当日核对”重新核对。`)
    } else {
      ElMessage.error(`同步失败：${res.error || '未知错误'}。本次同步未写入任何数据，请查看同步记录与操作日志。`)
    }
    await loadRuns()
  } catch (e) { ElMessage.error('同步失败：' + e.message) }
  finally { syncing.value = false }
}
async function loadRuns() {
  if (!(store.isAdmin || store.isHr)) return
  try { const p = await api('/api/dingtalk/sync-runs?page=1&size=10'); syncRuns.value = p.records || [] } catch { /* 忽略 */ }
}
async function load() {
  try { results.value = await api(`/api/check?date=${date.value}`) }
  catch (e) { ElMessage.error('加载失败：' + e.message) }
}
onMounted(async () => {
  await load()
  // 手动同步按部门名过滤，要调部门名列表接口；/groups 返回的是考勤组对象数组，塞进下拉会变成 [object Object]
  try { departments.value = await api('/api/employees/departments') } catch { /* 忽略 */ }
  await loadRuns()
})
</script>
<template>
  <div class="card">
    <h2>每日核对</h2>
    <p>规则：已批准请假当天记为正常（请假）；无打卡记录记为缺勤；每段单独核对——上班打卡晚于段开始 15 分钟以上为该段迟到，下班打卡早于段结束 15 分钟以上为该段早退，段内缺卡也算异常；多段班次（如普工班）一天打 2×段数次卡，任一段异常当天即异常。每天凌晨 1 点后端也会自动核对前一天。</p>
    <div class="row">
      <el-date-picker v-model="date" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" />
      <el-button v-if="store.canWrite" type="primary" @click="run">运行当日核对</el-button>
      <el-button @click="load">查看结果</el-button>
    </div>
    <div class="row" v-if="store.isAdmin || store.isHr">
      <span>手动同步钉钉打卡：</span>
      <el-date-picker v-model="range" type="daterange" range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" value-format="YYYY-MM-DD" />
      <el-select v-model="dept" placeholder="全部部门" clearable style="width: 140px">
        <el-option v-for="d in departments" :key="d" :label="d" :value="d" />
      </el-select>
      <el-button type="primary" :loading="syncing" @click="syncDingTalk">手动同步</el-button>
      <span class="hint">真实模式调钉钉 /attendance/list（批量）+ /attendance/listrecord（详情）；演示模式生成 Mock 打卡。同步失败整单回滚、不写库，并通知管理员与人事。</span>
    </div>
    <div v-if="syncResult" class="card" style="background: #f9fafb">
      <b>本次同步结果</b>：
      <el-tag :type="syncResult.status === 'SUCCESS' ? 'success' : 'danger'">{{ syncResult.status === 'SUCCESS' ? '成功' : '失败' }}</el-tag>
      <span> 同步单号 #{{ syncResult.runId }} · {{ syncResult.start }} 至 {{ syncResult.end }} · 来源 {{ syncResult.source }} · 共 {{ syncResult.totalUsers }} 人（成功 {{ syncResult.successCount }} / 失败 {{ syncResult.failCount }}）· 新增 {{ syncResult.newRecords }} 条、更新 {{ syncResult.updatedRecords }} 条、跳过 {{ syncResult.skippedUsers }} 人 · 耗时 {{ syncResult.durationMs }} 毫秒</span>
      <div v-if="syncResult.error" class="bad">失败原因：{{ syncResult.error }}</div>
    </div>
    <div v-if="(store.isAdmin || store.isHr) && syncRuns.length">
      <h3>同步记录（最近 10 次）</h3>
      <el-table :data="syncRuns" stripe style="width: 100%">
        <el-table-column prop="id" label="单号" width="70" />
        <el-table-column label="日期范围" width="190">
          <template #default="{ row }">{{ row.startDate }} 至 {{ row.endDate }}</template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUCCESS' ? 'success' : row.status === 'FAILED' ? 'danger' : 'warning'">{{ row.status === 'SUCCESS' ? '成功' : row.status === 'FAILED' ? '失败' : row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="人数" width="110">
          <template #default="{ row }">{{ row.successCount }}/{{ row.totalUsers }}</template>
        </el-table-column>
        <el-table-column label="新增/更新" width="100">
          <template #default="{ row }">{{ row.newRecords }}/{{ row.updatedRecords }}</template>
        </el-table-column>
        <el-table-column prop="triggeredBy" label="触发" width="90">
          <template #default="{ row }">{{ row.triggeredBy === 'MANUAL' ? '手动' : '定时' }}</template>
        </el-table-column>
        <el-table-column prop="operatorName" label="操作人" width="100" />
        <el-table-column prop="errorMessage" label="失败原因" show-overflow-tooltip />
      </el-table>
    </div>
    <el-table :data="results" stripe style="width: 100%">
      <el-table-column prop="employeeId" label="员工 ID" width="90" />
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'NORMAL' ? 'success' : 'danger'">{{ row.status === 'NORMAL' ? '正常' : '异常' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="reason" label="原因" />
      <el-table-column prop="scheduledHours" label="排班小时" width="90" />
      <el-table-column prop="actualHours" label="实际小时" width="90" />
      <el-table-column label="各段打卡（实际 / 应打）" min-width="260">
        <template #default="{ row }">
          <div v-for="s in (row.segmentDetails || [])" :key="s.label" :class="s.normal ? '' : 'bad'">
            <span v-if="s.label">{{ s.label }} </span>{{ s.actualIn ? s.actualIn.slice(0, 5) : '--:--' }} / {{ s.actualOut ? s.actualOut.slice(0, 5) : '--:--' }}
            （应 {{ s.expectedIn.slice(0, 5) }} / {{ s.expectedOut.slice(0, 5) }}）<span v-if="s.reason"> {{ s.reason }}</span>
          </div>
          <span v-if="!(row.segmentDetails || []).length" class="muted">—</span>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!results.length">暂无核对结果。</p>
  </div>
</template>
