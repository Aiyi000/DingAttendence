<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()

const shifts = ref([])
const departments = ref([])
const editing = ref(false)
const form = ref(blank())
/** 班次是全局基础数据：管理员与人事可新建 / 编辑 / 删除，部门负责人仅可查看。 */
const canManageShift = computed(() => store.isAdmin || store.isHr)

function blank() {
  return { id: null, name: '', code: '', startTime: '09:00', endTime: '18:00',
    segments: [{ startTime: '09:00', endTime: '18:00' }],
    restMinutes: 60, color: '#2563eb', enabled: true, remark: '',
    allDepartments: true, departments: [] }
}

/** 适用部门文案：全部部门，或列出部门名。 */
function deptText(s) {
  if (s.allDepartments) return '全部部门'
  return (s.departments || []).join('、') || '—'
}

/** 前端预览工时：各段时长之和减休息（与后端 ShiftService.calcWorkHours 同一算法）。 */
const previewHours = computed(() => {
  const segs = form.value.segments?.length ? form.value.segments : [{ startTime: form.value.startTime, endTime: form.value.endTime }]
  const toMin = t => { const [h, m] = (t || '00:00').split(':').map(Number); return h * 60 + m }
  let minutes = 0
  for (const s of segs) {
    if (!s.startTime || !s.endTime) return 0
    let m = toMin(s.endTime) - toMin(s.startTime)
    if (m <= 0) m += 24 * 60
    minutes += m
  }
  minutes -= Math.max(0, Number(form.value.restMinutes) || 0)
  return Math.max(0, Math.round(minutes / 60 * 100) / 100)
})
const previewOvernight = computed(() => {
  const segs = form.value.segments?.length ? form.value.segments : []
  if (!segs.length) return form.value.startTime && form.value.endTime && form.value.endTime <= form.value.startTime
  const last = segs[segs.length - 1]
  return last.startTime && last.endTime && last.endTime <= last.startTime
})
const previewSpan = computed(() => {
  const segs = form.value.segments?.length ? form.value.segments : []
  if (!segs.length) return `${form.value.startTime} – ${form.value.endTime}`
  return `${segs[0].startTime} – ${segs[segs.length - 1].endTime}`
})
function segmentsText(s) {
  if (s.segments?.length > 1) return s.segments.map(g => `${g.startTime}-${g.endTime}`).join(' / ')
  return `${s.startTime} – ${s.endTime}`
}
function addSegment() { form.value.segments.push({ startTime: '13:00', endTime: '18:00' }) }
function removeSegment(i) { if (form.value.segments.length > 1) form.value.segments.splice(i, 1) }

async function load() {
  try {
    shifts.value = await api('/api/shifts')
    departments.value = await api('/api/employees/departments')
  }
  catch (e) { ElMessage.error('加载失败：' + e.message) }
}
function startCreate() { form.value = blank(); editing.value = true }
function startEdit(s) {
  const segs = s.segments?.length
    ? s.segments.map(g => ({ startTime: g.startTime?.slice(0, 5), endTime: g.endTime?.slice(0, 5) }))
    : [{ startTime: s.startTime?.slice(0, 5), endTime: s.endTime?.slice(0, 5) }]
  form.value = { ...s, startTime: s.startTime?.slice(0, 5), endTime: s.endTime?.slice(0, 5), segments: segs,
    allDepartments: s.allDepartments !== false, departments: [...(s.departments || [])] }
  editing.value = true
}
async function save() {
  try {
    if (!form.value.name.trim()) { ElMessage.warning('请填写班次名称'); return }
    if (!form.value.code.trim()) { ElMessage.warning('请填写班次编码（如 DAY）'); return }
    const segs = (form.value.segments || []).filter(s => s.startTime && s.endTime)
    if (!segs.length) { ElMessage.warning('请至少填写一段工作时间'); return }
    if (!form.value.allDepartments && !(form.value.departments || []).length) {
      ElMessage.warning('未勾选“全部部门”时请至少选择一个适用部门'); return
    }
    const body = { ...form.value, restMinutes: Number(form.value.restMinutes) || 0,
      segments: segs, startTime: segs[0].startTime, endTime: segs[segs.length - 1].endTime }
    if (body.id) await api(`/api/shifts/${body.id}`, { method: 'PUT', body })
    else await api('/api/shifts', { method: 'POST', body })
    ElMessage.success('班次已保存')
    editing.value = false
    await load()
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
}
async function remove(s) {
  try {
    await ElMessageBox.confirm(`确定删除班次「${s.name}」吗？已有排班使用它时无法删除。`, '删除班次', { type: 'warning' })
  } catch { return }
  try { await api(`/api/shifts/${s.id}`, { method: 'DELETE' }); ElMessage.success('已删除'); await load() }
  catch (e) { ElMessage.error('删除失败：' + e.message) }
}
async function toggleEnabled(s) {
  try { await api(`/api/shifts/${s.id}`, { method: 'PUT', body: { ...s, enabled: !s.enabled } }); ElMessage.success(s.enabled ? '已停用' : '已启用'); await load() }
  catch (e) { ElMessage.error('操作失败：' + e.message) }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>班次管理</h2>
    <p>一个班次可由多个工作段组成（如普工班上午 08:00–12:00 + 下午 13:00–18:00，一天打 4 次卡）；下班时间小于等于上班时间时视为跨夜班（次日下班），工作小时按“各段时长之和 − 休息分钟”自动算，段间间隔（如午休）本身不计入工时。停用的班次排班时不再可选，已有排班不受影响。班次可分配给部门使用：默认全部部门可用，也可以只分配给一个或多个部门，不同部门在排班时只能看到和设置自己部门可用的班次。班次是全局基础数据，管理员与人事可新建 / 编辑 / 删除，部门负责人仅可查看本部门可用的班次。</p>
    <el-button v-if="canManageShift" type="primary" @click="startCreate">新建班次</el-button>
    <el-table :data="shifts" stripe style="width: 100%; margin-top: 12px">
      <el-table-column label="班次" min-width="120">
        <template #default="{ row }"><span class="chip" :style="{ background: row.color }">&nbsp;</span> {{ row.name }}</template>
      </el-table-column>
      <el-table-column prop="code" label="编码" width="90" />
      <el-table-column label="上班 – 下班" min-width="170">
        <template #default="{ row }">
          {{ segmentsText(row) }}
          <el-tag v-if="row.overnight" type="danger" size="small">跨夜</el-tag>
          <el-tag v-if="row.segments?.length > 1" type="warning" size="small">{{ row.segments.length }} 段</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="工作小时" width="100">
        <template #default="{ row }">{{ row.workHours }} 小时</template>
      </el-table-column>
      <el-table-column label="休息" width="90">
        <template #default="{ row }">{{ row.restMinutes }} 分钟</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }"><el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag></template>
      </el-table-column>
      <el-table-column label="适用部门" min-width="130">
        <template #default="{ row }">{{ deptText(row) }}</template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" />
      <el-table-column v-if="canManageShift" label="操作" width="220">
        <template #default="{ row }">
          <el-button size="small" @click="startEdit(row)">编辑</el-button>
          <el-button size="small" @click="toggleEnabled(row)">{{ row.enabled ? '停用' : '启用' }}</el-button>
          <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!shifts.length">暂无班次，点“新建班次”或在仪表盘点“一键生成演示数据”可生成白班 / 夜班 / 半天班 / 普工班（两段）。</p>
  </div>

  <el-dialog v-model="editing" :title="form.id ? '编辑班次' : '新建班次'" width="560px">
    <el-form :model="form" label-width="120px">
      <el-form-item label="班次名称"><el-input v-model="form.name" placeholder="如：白班" /></el-form-item>
      <el-form-item label="班次编码"><el-input v-model="form.code" placeholder="如：DAY，全局唯一" /></el-form-item>
      <el-form-item label="适用部门">
        <div>
          <el-checkbox v-model="form.allDepartments">全部部门</el-checkbox>
          <el-select v-model="form.departments" multiple placeholder="不勾选全部部门时，选择适用部门" :disabled="form.allDepartments" style="width: 100%; margin-top: 6px">
            <el-option v-for="d in departments" :key="d" :label="d" :value="d" />
          </el-select>
          <div class="muted">只分配给指定部门后，其他部门在排班时看不到、也排不了这个班次；已有排班不受影响。</div>
        </div>
      </el-form-item>
      <el-form-item label="班内休息（分钟）"><el-input-number v-model="form.restMinutes" :min="0" /></el-form-item>
      <el-form-item label="配色"><el-color-picker v-model="form.color" /></el-form-item>
      <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
      <el-form-item label="备注"><el-input v-model="form.remark" placeholder="可选" /></el-form-item>
      <el-form-item label="工作时段">
        <div class="seg-editor">
          <div class="seg-head">
            <span>可多段，如上午 + 下午；每段一天打两次卡</span>
            <el-button size="small" @click="addSegment">+ 添加一段</el-button>
          </div>
          <div v-for="(seg, i) in form.segments" :key="i" class="seg-row">
            <span class="seg-label">{{ form.segments.length === 2 ? (i === 0 ? '上午' : '下午') : `第 ${i + 1} 段` }}</span>
            <el-time-picker v-model="seg.startTime" value-format="HH:mm" format="HH:mm" placeholder="上班" style="width: 110px" />
            –
            <el-time-picker v-model="seg.endTime" value-format="HH:mm" format="HH:mm" placeholder="下班" style="width: 110px" />
            <el-button v-if="form.segments.length > 1" size="small" type="danger" @click="removeSegment(i)">删除</el-button>
          </div>
          <div class="muted">段间间隔（如 12:00–13:00 午休）本身不计入工时；每段下班 ≤ 上班视为跨夜，只允许最后一段跨夜。</div>
        </div>
      </el-form-item>
    </el-form>
    <p>预览：{{ previewSpan }}
      <span v-if="previewOvernight" class="bad">（跨夜，次日下班）</span>，
      工作小时约 <b>{{ previewHours }}</b> 小时（各段时长之和，已扣休息 {{ form.restMinutes }} 分钟）。</p>
    <template #footer>
      <el-button @click="editing = false">取消</el-button>
      <el-button type="primary" @click="save">保存班次</el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
.chip { display: inline-block; width: 12px; height: 12px; border-radius: 4px; margin-right: 4px; }
.seg-editor { border: 1px solid #e5e7eb; border-radius: 8px; padding: 10px 12px; width: 100%; }
.seg-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; font-weight: 600; }
.seg-row { display: flex; align-items: center; gap: 6px; margin: 6px 0; }
.seg-label { min-width: 44px; }
.muted { color: #6b7280; font-size: 12px; }
</style>
