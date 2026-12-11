<script setup>
import { ref, computed, onMounted } from 'vue'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
const year = ref(new Date().getFullYear())
const rows = ref([])
async function load() {
  rows.value = await api(`/api/holiday-balances?year=${year.value}`)
  await loadLeaveBalances()
}
async function recalc() { await api(`/api/holiday-balances/recalculate?year=${year.value}`, { method: 'POST' }); await load() }

/* ---------- 各假期余额（通用余额表 /api/leave-balances） ---------- */
const leaveBalances = ref([])
const leaveBalanceLoading = ref(false)
async function loadLeaveBalances() {
  leaveBalanceLoading.value = true
  try { leaveBalances.value = await api(`/api/leave-balances?year=${year.value}`) || [] }
  catch { leaveBalances.value = [] } // 后端未就绪时只显示年假区
  finally { leaveBalanceLoading.value = false }
}
/** 按员工分组、按类型透视：每人一行，各类型一列，显示剩余小时。 */
const leaveTypeColumns = computed(() => {
  const seen = new Map()
  for (const b of leaveBalances.value) {
    if (!seen.has(b.leaveTypeCode)) seen.set(b.leaveTypeCode, b.leaveTypeName || b.leaveTypeCode)
  }
  return [...seen.entries()].map(([code, name]) => ({ code, name }))
})
const leaveBalanceRows = computed(() => {
  const byEmp = new Map()
  for (const b of leaveBalances.value) {
    if (!byEmp.has(b.employeeId)) byEmp.set(b.employeeId, { employeeId: b.employeeId, name: b.name, deptName: b.deptName, balances: {} })
    byEmp.get(b.employeeId).balances[b.leaveTypeCode] = b
  }
  return [...byEmp.values()]
})
const pushMsg = ref('')
async function pushToDingTalk() {
  pushMsg.value = '正在推送到钉钉…（调 vacation/quota/update，需先配置年假 leave_code）'
  const res = await api(`/api/dingtalk/holiday-balance/push?year=${year.value}`, { method: 'POST' })
  pushMsg.value = `推送完成：${res.pushed} 人，钉钉返回见后端日志 / 返回结果。`
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>假期余额</h2>
    <p>年假规则（示例规则，可配置）：按截至当年 1 月 1 日的工龄，&lt;1 年 0 天；1-10 年 5 天；10-20 年 10 天；≥20 年 15 天，每天 8 小时。这不是法律标准，请按公司制度在 application.properties 中修改。</p>
    <div class="row"><input type="number" v-model.number="year" /><button @click="load">查看</button><button v-if="store.isAdmin" class="primary" @click="recalc">重新计算本年年假</button><button v-if="store.isAdmin" @click="pushToDingTalk">推送剩余年假到钉钉</button><span class="msg">{{ pushMsg }}</span></div>
    <table v-if="rows.length">
      <thead><tr><th>姓名</th><th>部门</th><th>年假总额（小时/天）</th><th>已用（小时）</th><th>剩余（小时/天）</th><th>病假已用</th><th>事假已用</th></tr></thead>
      <tbody>
        <tr v-for="r in rows" :key="r.employeeId">
          <td>{{ r.name }}</td><td>{{ r.deptName }}</td><td>{{ r.annualTotal }} / {{ r.annualTotalDays }} 天</td><td>{{ r.annualUsed }}</td><td>{{ r.annualRemaining }} / {{ r.annualRemainingDays }} 天</td><td>{{ r.sickUsed }}</td><td>{{ r.personalUsed }}</td>
        </tr>
      </tbody>
    </table>

    <h3 style="margin-top: 20px">各假期余额（{{ year }} 年）</h3>
    <p class="muted">按假期类型汇总的通用余额：总额 / 已用 / 剩余（小时）。调休假余额由加班转换产生，婚假 / 产假 / 丧假按类型定额生成。</p>
    <el-table :data="leaveBalanceRows" stripe style="width: 100%" v-loading="leaveBalanceLoading">
      <el-table-column prop="name" label="姓名" width="110" />
      <el-table-column prop="deptName" label="部门" width="110" />
      <el-table-column v-for="col in leaveTypeColumns" :key="col.code" :label="col.name + '（剩余/小时）'" min-width="130">
        <template #default="{ row }">
          <span v-if="row.balances[col.code]">{{ row.balances[col.code].remainingHours ?? '—' }}</span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!leaveBalanceRows.length && !leaveBalanceLoading" class="muted">暂无各假期余额数据（该年尚未生成通用余额，或后端接口未就绪）。</p>
  </div>
</template>
<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
</style>
