<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'

const store = useAppStore()
const year = ref(new Date().getFullYear() + 1)
const rows = ref([])
const loading = ref(false)
const dialogVisible = ref(false)
const form = ref(blankForm())

const TYPE_LABEL = { HOLIDAY: '放假日', ADJUSTED_WORKDAY: '调休上班日', COMPANY_HOLIDAY: '公司自定假' }
const TYPE_TAG = { HOLIDAY: 'danger', ADJUSTED_WORKDAY: 'warning', COMPANY_HOLIDAY: 'info' }
const weekNames = ['日', '一', '二', '三', '四', '五', '六']
const weekday = d => '周' + weekNames[new Date(d + 'T00:00:00').getDay()]

function blankForm() {
  return { id: null, calDate: '', dayType: 'COMPANY_HOLIDAY', name: '', statutory: false }
}

async function load() {
  loading.value = true
  try {
    rows.value = await api(`/api/work-calendar/year?year=${year.value}`)
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}

function openCreate() {
  form.value = blankForm()
  dialogVisible.value = true
}
function openEdit(row) {
  form.value = { id: row.id, calDate: row.calDate, dayType: row.dayType, name: row.name, statutory: row.statutory }
  dialogVisible.value = true
}

async function save() {
  if (!form.value.calDate) { ElMessage.warning('请选择日期'); return }
  if (!form.value.name.trim()) { ElMessage.warning('请填写名称'); return }
  try {
    if (form.value.id) await api(`/api/work-calendar/${form.value.id}`, { method: 'PUT', body: form.value })
    else await api('/api/work-calendar', { method: 'POST', body: form.value })
    ElMessage.success('已保存')
    dialogVisible.value = false
    year.value = Number(form.value.calDate.slice(0, 4))
    load()
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除 ${row.calDate}「${row.name}」？删除后该日恢复按星期推导（周一至周五上班、周末休息）。`, '确认删除', { type: 'warning' })
  } catch { return }
  try {
    await api(`/api/work-calendar/${row.id}`, { method: 'DELETE' })
    ElMessage.success('已删除')
    load()
  } catch (e) { ElMessage.error('删除失败：' + e.message) }
}

onMounted(load)
</script>

<template>
  <div>
    <h2>节假日历</h2>
    <p class="muted">
      只登记例外日期：放假日、调休上班日、公司自定假；普通周一至周五上班、周六周日休息自动推导。
      「法定日本日」决定加班折算档位——连休里只有一部分是法定日（如春节 9 天里除夕至初三 4 天），
      法定日加班按节假日比例、连休其他休息日按周末比例、调休上班日按工作日比例。
      每年官方安排公布后，在这里录入下一年即可。2027 年已预置。
    </p>
    <div class="row">
      <label>年份
        <el-input-number v-model="year" :controls="false" style="width: 110px" @change="load" />
      </label>
      <el-button type="primary" @click="openCreate">新增例外日期</el-button>
      <span class="muted">共 {{ rows.length }} 条</span>
    </div>
    <el-table :data="rows" v-loading="loading" stripe style="width: 100%">
      <el-table-column prop="calDate" label="日期" width="130" />
      <el-table-column label="星期" width="80">
        <template #default="{ row }">{{ weekday(row.calDate) }}</template>
      </el-table-column>
      <el-table-column label="类型" width="130">
        <template #default="{ row }">
          <el-tag :type="TYPE_TAG[row.dayType]">{{ TYPE_LABEL[row.dayType] || row.dayType }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="名称" />
      <el-table-column label="法定日本日" width="120">
        <template #default="{ row }">
          <el-tag v-if="row.statutory" type="danger">法定日</el-tag>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="150">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="store.isAdmin" size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!rows.length && !loading" class="muted">{{ year }} 年还没有登记例外日期，排班与加班判定将只按星期推导。</p>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑例外日期' : '新增例外日期'" width="480px">
      <el-form :model="form" label-width="110px">
        <el-form-item label="日期">
          <el-date-picker v-model="form.calDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.dayType" style="width: 100%">
            <el-option value="HOLIDAY" label="放假日（法定节假日放假）" />
            <el-option value="ADJUSTED_WORKDAY" label="调休上班日（周末补班）" />
            <el-option value="COMPANY_HOLIDAY" label="公司自定假" />
          </el-select>
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="form.name" placeholder="如 元旦 / 春节 / 调休上班 / 公司年会假" />
        </el-form-item>
        <el-form-item v-if="form.dayType === 'HOLIDAY'" label="法定日本日">
          <el-switch v-model="form.statutory" />
          <span class="muted" style="margin-left: 8px">勾选后当天加班按节假日比例折算</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.row { display: flex; align-items: center; gap: 12px; margin: 12px 0; }
.muted { color: #6b7280; }
</style>
