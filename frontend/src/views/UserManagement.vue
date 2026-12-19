<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'

const store = useAppStore()
const users = ref([])
const managers = ref({})
const roles = ref([])
const departments = ref(['技术部', '人事部', '财务部'])
const employees = ref([])

const form = ref({ id: null, username: '', password: '', displayName: '', role: 'DEPT_MANAGER', department: '', employeeId: '', enabled: true })
const editing = ref(false)
const resetId = ref(null)
const resetPassword = ref('')

const roleLabel = r => ({ ADMIN: '管理员', HR: '人事', DEPT_MANAGER: '部门负责人', EMPLOYEE: '普通员工' }[r] || r)
const roleTagType = r => ({ ADMIN: 'danger', HR: '', DEPT_MANAGER: 'warning' }[r] || 'info')
const deptOptions = computed(() => {
  const fromEmps = [...new Set(employees.value.map(e => e.deptName).filter(Boolean))]
  return [...new Set([...departments.value, ...fromEmps])]
})
const managerOf = dept => managers.value[dept]

async function load() {
  try {
    users.value = await api('/api/users')
    managers.value = await api('/api/users/managers')
    roles.value = await api('/api/users/roles')
    employees.value = await api('/api/employees')
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
}
function startCreate() {
  form.value = { id: null, username: '', password: '', displayName: '', role: 'DEPT_MANAGER', department: '', employeeId: '', enabled: true }
  editing.value = true
}
function startEdit(u) {
  form.value = { id: u.id, username: u.username, password: '', displayName: u.displayName, role: u.role, department: u.department || '', employeeId: u.employeeId || '', enabled: u.enabled }
  editing.value = true
}
async function save() {
  if (!store.isAdmin) { ElMessage.warning('人事角色仅可查看，不能修改账号'); return }
  try {
    const body = { ...form.value, employeeId: form.value.employeeId === '' ? null : Number(form.value.employeeId) }
    if (form.value.id) await api(`/api/users/${form.value.id}`, { method: 'PUT', body })
    else await api('/api/users', { method: 'POST', body })
    ElMessage.success('已保存')
    editing.value = false
    await load()
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
}
async function toggleEnabled(u) {
  if (!store.isAdmin) { ElMessage.warning('人事角色仅可查看，不能修改账号'); return }
  try {
    await api(`/api/users/${u.id}/toggle-enabled`, { method: 'POST', body: { enabled: !u.enabled } })
    ElMessage.success(u.enabled ? '已停用' : '已启用')
    await load()
  } catch (e) { ElMessage.error('操作失败：' + e.message) }
}
async function doReset() {
  if (!store.isAdmin) { ElMessage.warning('人事角色仅可查看，不能修改账号'); return }
  if (!resetPassword.value || resetPassword.value.length < 6) { ElMessage.warning('新密码至少 6 位'); return }
  try {
    await api(`/api/users/${resetId.value}/reset-password`, { method: 'POST', body: { password: resetPassword.value } })
    ElMessage.success('密码已重置')
    resetId.value = null
    resetPassword.value = ''
  } catch (e) { ElMessage.error('重置失败：' + e.message) }
}
async function remove(u) {
  if (!store.isAdmin) { ElMessage.warning('人事角色仅可查看，不能修改账号'); return }
  try {
    await ElMessageBox.confirm(`确定删除账号 ${u.username}（${u.displayName}）吗？`, '删除账号', { type: 'warning' })
  } catch { return }
  try { await api(`/api/users/${u.id}`, { method: 'DELETE' }); ElMessage.success('已删除'); await load() }
  catch (e) { ElMessage.error('删除失败：' + e.message) }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>用户管理 <small>（管理员可编辑，人事仅可查看）</small></h2>
    <p>账号分三种角色：<b>管理员</b>可看可改全部数据；<b>人事</b>可看全部数据、不能修改（班次定义除外，见“班次管理”页）；<b>部门负责人</b>只能看改本部门的数据，且看不到本页。每个部门只能有一位负责人：把某人设为某部门负责人时，该部门原负责人自动卸任（账号保留，可另行分配）。</p>
    <p v-if="!store.isAdmin" class="warn-box" style="background:#eff6ff;border:1px solid #bfdbfe;border-radius:8px;padding:8px 10px">当前为人事角色，仅可查看账号与权限配置，不能新建、编辑、重置密码、启用/停用或删除账号。</p>
    <div class="row">
      <el-button v-if="store.isAdmin" type="primary" @click="startCreate">新建账号</el-button>
      <el-button @click="load">刷新</el-button>
    </div>
    <h3>各部门负责人</h3>
    <el-table :data="deptOptions" stripe style="width: 100%">
      <el-table-column label="部门">
        <template #default="{ row }">{{ row }}</template>
      </el-table-column>
      <el-table-column label="负责人">
        <template #default="{ row }">{{ managerOf(row) ? managerOf(row).displayName : '（未设置）' }}</template>
      </el-table-column>
      <el-table-column label="账号">
        <template #default="{ row }">{{ managerOf(row) ? managerOf(row).username : '' }}</template>
      </el-table-column>
    </el-table>
    <h3>全部账号</h3>
    <el-table :data="users" stripe style="width: 100%">
      <el-table-column prop="username" label="用户名" />
      <el-table-column prop="displayName" label="姓名" />
      <el-table-column label="角色" width="120">
        <template #default="{ row }"><el-tag :type="roleTagType(row.role)">{{ roleLabel(row.role) }}</el-tag></template>
      </el-table-column>
      <el-table-column label="管辖部门">
        <template #default="{ row }">{{ row.department || '—' }}</template>
      </el-table-column>
      <el-table-column label="关联员工">
        <template #default="{ row }">{{ row.employeeId || '—' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }"><el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag></template>
      </el-table-column>
      <el-table-column v-if="store.isAdmin" label="操作" width="300">
        <template #default="{ row }">
          <el-button size="small" @click="startEdit(row)">编辑</el-button>
          <el-button size="small" @click="toggleEnabled(row)">{{ row.enabled ? '停用' : '启用' }}</el-button>
          <el-button size="small" @click="resetId = row.id">重置密码</el-button>
          <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>

  <el-dialog v-model="editing" :title="form.id ? '编辑账号' : '新建账号'" width="560px">
    <el-form :model="form" label-width="110px">
      <el-form-item label="用户名"><el-input v-model="form.username" :disabled="!!form.id" placeholder="登录用，唯一" /></el-form-item>
      <el-form-item label="姓名"><el-input v-model="form.displayName" placeholder="如 张三" /></el-form-item>
      <el-form-item label="密码"><el-input v-model="form.password" type="password" show-password :placeholder="form.id ? '留空表示不改密码' : '新建账号必填'" /></el-form-item>
      <el-form-item label="角色">
        <el-select v-model="form.role" style="width: 100%">
          <el-option v-for="r in roles" :key="r.value" :value="r.value" :label="r.label" />
        </el-select>
      </el-form-item>
      <el-form-item label="管辖部门">
        <el-select v-model="form.department" :disabled="form.role !== 'DEPT_MANAGER'" placeholder="部门负责人必填" style="width: 100%">
          <el-option value="" label="请选择" />
          <el-option v-for="d in deptOptions" :key="d" :value="d" :label="d" />
        </el-select>
      </el-form-item>
      <el-form-item label="关联员工">
        <el-select v-model="form.employeeId" placeholder="可选" style="width: 100%">
          <el-option value="" label="不关联" />
          <el-option v-for="e in employees" :key="e.id" :value="e.id" :label="`${e.name}（${e.deptName}）`" />
        </el-select>
      </el-form-item>
      <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
    </el-form>
    <p v-if="form.role === 'DEPT_MANAGER' && form.department">注意：保存后，该部门原负责人将自动卸任。</p>
    <template #footer>
      <el-button @click="editing = false">取消</el-button>
      <el-button type="primary" @click="save">保存</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="resetId !== null" title="重置密码" width="420px" @update:model-value="v => { if (!v) resetId = null }" @closed="resetPassword = ''">
    <el-form label-width="110px">
      <el-form-item label="新密码（至少 6 位）">
        <el-input v-model="resetPassword" type="password" show-password />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="resetId = null">取消</el-button>
      <el-button type="primary" @click="doReset">确认重置</el-button>
    </template>
  </el-dialog>
</template>
