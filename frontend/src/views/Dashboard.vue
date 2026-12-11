<script setup>
import { ref, onMounted } from 'vue'
import { api, today } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
const checks = ref([])
const date = ref(today())
async function load() {
  checks.value = await api(`/api/check?date=${date.value}`)
  if (!store.employees.length) await store.loadEmployees()
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>仪表盘</h2>
    <p>员工总数：{{ store.employees.length }} 人</p>
    <div class="row">
      <button v-if="store.isAdmin" class="primary" @click="store.seedDemo">一键生成演示数据</button>
      <span class="msg">{{ store.message }}</span>
    </div>
    <p>使用步骤：1）人员管理页同步钉钉人员（默认演示数据）；2）批量排班页给本周排班；3）每日核对页运行核对；4）月度报表页看各部门考勤。</p>
  </div>
  <div class="card">
    <h3>今日核对（{{ date }}）</h3>
    <div class="row"><input type="date" v-model="date" /><button @click="load">刷新</button></div>
    <p v-if="!checks.length">暂无核对结果，请先去“每日核对”页运行核对。</p>
    <table v-else>
      <thead><tr><th>员工 ID</th><th>状态</th><th>原因</th><th>排班小时</th><th>实际小时</th></tr></thead>
      <tbody>
        <tr v-for="c in checks" :key="c.id">
          <td>{{ c.employeeId }}</td>
          <td :class="c.status === 'NORMAL' ? 'good' : 'bad'">{{ c.status === 'NORMAL' ? '正常' : '异常' }}</td>
          <td>{{ c.reason }}</td><td>{{ c.scheduledHours }}</td><td>{{ c.actualHours }}</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
