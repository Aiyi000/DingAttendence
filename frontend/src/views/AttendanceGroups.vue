<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'

const store = useAppStore()
const MODE_LABELS = { AUTO_COMP_OFF: '自动转调休', AUTO_WORK_HOURS: '自动转工时', MANUAL: '人工选择' }
const groups = ref([])
const employees = ref([])
const loading = ref(false)

const groupNameById = computed(() => {
  const m = {}
  for (const g of groups.value) m[g.groupId] = g.name
  return m
})
const ungroupedCount = computed(() =>
  employees.value.filter(e => !e.groupId || !groupNameById.value[e.groupId]).length)

async function load() {
  loading.value = true
  try {
    groups.value = await api('/api/attendance-groups') || []
    employees.value = await api('/api/employees') || []
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}

// ---- 新建 / 编辑 ----
const dialogVisible = ref(false)
const saving = ref(false)
const editing = ref(null) // null = 新建；否则为被编辑的组
const formName = ref('')
const selectedIds = ref([])
const deptFilter = ref('')
const keyword = ref('')

const departments = computed(() =>
  [...new Set(employees.value.map(e => e.deptName).filter(Boolean))])
const filteredEmployees = computed(() => employees.value.filter(e =>
  (!deptFilter.value || e.deptName === deptFilter.value) &&
  (!keyword.value || e.name.includes(keyword.value))))

function openCreate() {
  editing.value = null
  formName.value = ''
  selectedIds.value = []
  deptFilter.value = ''
  keyword.value = ''
  dialogVisible.value = true
}
function openEdit(row) {
  editing.value = row
  formName.value = row.name
  selectedIds.value = row.members.map(m => m.id)
  deptFilter.value = ''
  keyword.value = ''
  dialogVisible.value = true
}
function selectFiltered() {
  const set = new Set(selectedIds.value)
  for (const e of filteredEmployees.value) set.add(e.id)
  selectedIds.value = [...set]
}
function currentGroupLabel(e) {
  if (!e.groupId) return '未分组'
  if (editing.value && e.groupId === editing.value.groupId) return '本组'
  return '现属「' + (groupNameById.value[e.groupId] || e.groupId) + '」'
}
async function save() {
  if (!formName.value.trim()) { ElMessage.warning('请填写考勤组名称'); return }
  saving.value = true
  try {
    const body = { name: formName.value.trim(), memberIds: selectedIds.value }
    if (editing.value) {
      await api(`/api/attendance-groups/${encodeURIComponent(editing.value.groupId)}`, { method: 'PUT', body })
      ElMessage.success(`考勤组「${body.name}」已保存（${selectedIds.value.length} 人）`)
    } else {
      await api('/api/attendance-groups', { method: 'POST', body })
      ElMessage.success(`考勤组「${body.name}」已创建（${selectedIds.value.length} 人）`)
    }
    dialogVisible.value = false
    await load()
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
  finally { saving.value = false }
}
async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除考勤组「${row.name}」吗？组内 ${row.memberCount} 名成员将变为未分组，该组的加班策略一并删除。`,
      '删除考勤组', { type: 'warning' })
  } catch { return }
  try {
    await api(`/api/attendance-groups/${encodeURIComponent(row.groupId)}`, { method: 'DELETE' })
    ElMessage.success(`考勤组「${row.name}」已删除`)
    await load()
  } catch (e) { ElMessage.error('删除失败：' + e.message) }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>考勤组管理</h2>
    <p>自定义考勤组：按整个部门或部门内挑人建组，也可以跨部门混选。一人只在一个考勤组，把人选进新组会自动从原组移出；从组里移除的人变为未分组。排班、月度报表按考勤组筛选，加班策略也按考勤组配置。钉钉同步只给新员工设组，不会覆盖这里的自定义分组。</p>
    <div class="row">
      <el-button type="primary" @click="openCreate">新建考勤组</el-button>
      <span class="muted">共 {{ groups.length }} 个考勤组，未分组 {{ ungroupedCount }} 人</span>
    </div>
    <el-table :data="groups" stripe style="width: 100%" v-loading="loading">
      <el-table-column prop="name" label="考勤组" min-width="150" />
      <el-table-column prop="memberCount" label="成员数" width="90" />
      <el-table-column label="成员" min-width="260">
        <template #default="{ row }">
          <span v-if="row.members.length">{{ row.members.map(m => m.name).join('、') }}</span>
          <span v-else class="muted">暂无成员</span>
        </template>
      </el-table-column>
      <el-table-column label="加班策略" width="120">
        <template #default="{ row }">{{ MODE_LABELS[row.convertMode] || row.convertMode }}</template>
      </el-table-column>
      <el-table-column label="操作" width="150">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="store.isAdmin" size="small" type="danger" plain @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!groups.length && !loading" class="muted">暂无考勤组，点「新建考勤组」按部门或挑人建组。</p>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑考勤组' : '新建考勤组'" width="640px">
      <el-form label-width="90px">
        <el-form-item label="组名">
          <el-input v-model="formName" placeholder="如：技术部夜班组" maxlength="64" />
        </el-form-item>
        <el-form-item label="选成员">
          <div class="picker-tools">
            <el-select v-model="deptFilter" clearable placeholder="全部部门" style="width: 160px">
              <el-option v-for="d in departments" :key="d" :value="d" :label="d" />
            </el-select>
            <el-input v-model="keyword" clearable placeholder="搜姓名" style="width: 140px" />
            <el-button size="small" @click="selectFiltered">全选当前筛选</el-button>
            <el-button size="small" @click="selectedIds = []">清空</el-button>
            <span class="muted">已选 {{ selectedIds.length }} 人</span>
          </div>
          <div class="picker-list">
            <el-checkbox-group v-model="selectedIds">
              <div v-for="e in filteredEmployees" :key="e.id" class="picker-item">
                <el-checkbox :value="e.id">{{ e.name }}</el-checkbox>
                <span class="muted">{{ e.deptName || '未分部门' }} · {{ currentGroupLabel(e) }}</span>
              </div>
            </el-checkbox-group>
            <p v-if="!filteredEmployees.length" class="muted">没有符合筛选的员工。</p>
          </div>
          <p class="muted">按整个部门建组：先选部门，再点「全选当前筛选」；部门内挑人：直接勾选即可。选了已在其他组的人，保存后他会从原组移出。</p>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
.picker-tools { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 8px; }
.picker-list { max-height: 300px; overflow-y: auto; border: 1px solid #e5e7eb; border-radius: 6px; padding: 8px 12px; }
.picker-item { display: flex; align-items: center; gap: 10px; padding: 3px 0; }
</style>
