<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'

const CONVERT_MODE_OPTIONS = [
  { value: 'AUTO_COMP_OFF', label: '自动转调休' },
  { value: 'AUTO_WORK_HOURS', label: '自动转工时' },
  { value: 'MANUAL', label: '人工选择' },
]
const policies = ref([])
const loading = ref(false)
const saving = ref({})
async function load() {
  loading.value = true
  try {
    const list = await api('/api/overtime-policies') || []
    policies.value = list.map(p => ({
      groupId: p.groupId, groupName: p.groupName,
      convertMode: p.convertMode || 'MANUAL',
      ratioWeekday: p.ratioWeekday ?? 1.0,
      ratioWeekend: p.ratioWeekend ?? 1.0,
      ratioHoliday: p.ratioHoliday ?? 1.0,
    }))
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}
async function save(p) {
  const body = {
    convertMode: p.convertMode,
    ratioWeekday: Number(p.ratioWeekday) || 0,
    ratioWeekend: Number(p.ratioWeekend) || 0,
    ratioHoliday: Number(p.ratioHoliday) || 0,
  }
  if (body.ratioWeekday < 0 || body.ratioWeekend < 0 || body.ratioHoliday < 0) {
    ElMessage.warning('折算比例不能为负数'); return
  }
  saving.value[p.groupId] = true
  try {
    await api(`/api/overtime-policies/${encodeURIComponent(p.groupId)}`, { method: 'PUT', body })
    ElMessage.success(`「${p.groupName}」的加班策略已保存`)
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
  finally { saving.value[p.groupId] = false }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>加班策略</h2>
    <p>按考勤组配置加班审批通过后的转换方式：自动转调休（按比例计入调休假余额）、自动转工时（计入月度实际工时统计）、人工选择（由人事或部门负责人在“加班转换处理”页逐条处理）。折算比例为加班 1 小时换多少调休/工时，默认 1.0。流程级如配了“加班转换方式”覆盖，则以流程设置为准。</p>
    <el-table :data="policies" stripe style="width: 100%" v-loading="loading">
      <el-table-column prop="groupName" label="考勤组" min-width="140" />
      <el-table-column label="转换方式" width="190">
        <template #default="{ row }">
          <el-select v-model="row.convertMode" style="width: 100%">
            <el-option v-for="o in CONVERT_MODE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column label="工作日比例" width="130">
        <template #default="{ row }"><el-input-number v-model="row.ratioWeekday" :min="0" :step="0.1" :precision="1" style="width: 100%" /></template>
      </el-table-column>
      <el-table-column label="周末比例" width="130">
        <template #default="{ row }"><el-input-number v-model="row.ratioWeekend" :min="0" :step="0.1" :precision="1" style="width: 100%" /></template>
      </el-table-column>
      <el-table-column label="节假日比例" width="130">
        <template #default="{ row }"><el-input-number v-model="row.ratioHoliday" :min="0" :step="0.1" :precision="1" style="width: 100%" /></template>
      </el-table-column>
      <el-table-column label="操作" width="110">
        <template #default="{ row }">
          <el-button size="small" type="primary" :loading="saving[row.groupId]" @click="save(row)">保存</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!policies.length && !loading" class="muted">暂无考勤组，请先到「考勤组管理」新建考勤组。</p>
  </div>
</template>
<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
</style>
