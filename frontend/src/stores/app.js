import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { api } from '../api.js'

export const useAppStore = defineStore('app', () => {
  const employees = ref([])
  const loading = ref(false)
  const message = ref('')

  // ---- 登录状态（token + 用户信息存 localStorage，刷新后仍在） ----
  const token = ref(localStorage.getItem('attendance_token') || '')
  const user = ref(null)
  try { user.value = JSON.parse(localStorage.getItem('attendance_user') || 'null') } catch { user.value = null }
  let authChecked = false

  const isLoggedIn = computed(() => !!token.value && !!user.value)
  const role = computed(() => user.value?.role || '')
  const isAdmin = computed(() => role.value === 'ADMIN')
  const isHr = computed(() => role.value === 'HR')
  const isDeptManager = computed(() => role.value === 'DEPT_MANAGER')
  const isEmployee = computed(() => role.value === 'EMPLOYEE')
  /** 是否可写：人事与普通员工只读；管理员与部门负责人可写（部门负责人的范围由后端再拦）。 */
  const canWrite = computed(() => role.value === 'ADMIN' || role.value === 'DEPT_MANAGER')
  const managedDept = computed(() => user.value?.department || '')

  async function login(username, password) {
    const r = await api('/api/auth/login', { method: 'POST', body: { username, password } })
    return applyLogin(r)
  }
  /** 把已拿到的 {token, user} 写进登录态（账号密码登录与钉钉扫码登录共用）。 */
  function applyLogin(r) {
    token.value = r.token
    user.value = r.user
    localStorage.setItem('attendance_token', r.token)
    localStorage.setItem('attendance_user', JSON.stringify(r.user))
    return r.user
  }
  async function logout() {
    try { await api('/api/auth/logout', { method: 'POST' }) } catch { /* 已过期也照样退出 */ }
    token.value = ''
    user.value = null
    localStorage.removeItem('attendance_token')
    localStorage.removeItem('attendance_user')
  }
  /** 刷新后校验一次 token 是否还有效（无效则清掉登录态）。 */
  async function ensureAuth() {
    if (!token.value) return false
    if (user.value && authChecked) return true
    try {
      const me = await api('/api/auth/me')
      user.value = me
      localStorage.setItem('attendance_user', JSON.stringify(me))
      authChecked = true
      return true
    } catch {
      token.value = ''
      user.value = null
      localStorage.removeItem('attendance_token')
      localStorage.removeItem('attendance_user')
      return false
    }
  }

  async function loadEmployees() {
    loading.value = true
    try { employees.value = await api('/api/employees') } finally { loading.value = false }
  }
  async function syncDingTalk() {
    message.value = '正在同步钉钉人员…'
    employees.value = await api('/api/employees/sync-dingtalk', { method: 'POST' })
    message.value = `已同步 ${employees.value.length} 名员工`
  }
  async function seedDemo() {
    message.value = '正在生成演示数据…'
    const r = await api('/api/demo/seed', { method: 'POST' })
    await loadEmployees()
    message.value = `演示数据已生成：${r.employees} 名员工，${r.schedules} 条排班（本周）`
  }
  return { employees, loading, message, loadEmployees, syncDingTalk, seedDemo,
    token, user, isLoggedIn, role, isAdmin, isHr, isDeptManager, isEmployee, canWrite, managedDept,
    login, logout, ensureAuth, applyLogin }
})
