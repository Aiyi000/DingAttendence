<script setup>
import { onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
async function sync() {
  try { await store.syncDingTalk(); ElMessage.success(store.message) }
  catch (e) { ElMessage.error('同步失败：' + e.message) }
}
async function seed() {
  try { await store.seedDemo(); ElMessage.success(store.message) }
  catch (e) { ElMessage.error('生成失败：' + e.message) }
}
onMounted(() => store.loadEmployees())
</script>
<template>
  <div class="card">
    <h2>人员管理（钉钉同步）</h2>
    <p>人员来自钉钉考勤组接口同步（批量新增 / 成员详情 / 分页查询等 8 个接口，见后端 DingTalkService）。默认 mock 模式使用演示数据，不调用钉钉接口；填入真实 AppKey/AppSecret 并把 dingtalk.mock-mode 改为 false 后才会调用真实接口。</p>
    <div class="row">
      <el-button v-if="store.isAdmin" type="primary" @click="sync">同步钉钉人员</el-button>
      <el-button v-if="store.isAdmin" @click="seed">生成演示数据</el-button>
      <span class="msg">{{ store.message }}</span>
    </div>
    <el-table :data="store.employees" stripe style="width: 100%" v-loading="store.loading">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="userid" label="钉钉 userid" />
      <el-table-column prop="name" label="姓名" />
      <el-table-column prop="deptName" label="部门" />
      <el-table-column prop="groupId" label="考勤组" />
      <el-table-column prop="hireDate" label="入职日期" />
    </el-table>
    <p v-if="!store.employees.length">暂无人员，请先同步或生成演示数据。</p>
  </div>
</template>
