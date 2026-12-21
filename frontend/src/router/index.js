import { createRouter, createWebHistory } from 'vue-router'
import { useAppStore } from '../stores/app.js'
import Dashboard from '../views/Dashboard.vue'
import Employees from '../views/Employees.vue'
import Shifts from '../views/Shifts.vue'
import Scheduling from '../views/Scheduling.vue'
import DailyCheck from '../views/DailyCheck.vue'
import Leave from '../views/Leave.vue'
import HolidayBalance from '../views/HolidayBalance.vue'
import MonthlyReport from '../views/MonthlyReport.vue'
import Login from '../views/Login.vue'
import UserManagement from '../views/UserManagement.vue'
import OperationLog from '../views/OperationLog.vue'
import FlowCustomization from '../views/FlowCustomization.vue'
import LeaveTypes from '../views/LeaveTypes.vue'
import OvertimePolicies from '../views/OvertimePolicies.vue'
import OvertimeConversions from '../views/OvertimeConversions.vue'
import AttendanceGroups from '../views/AttendanceGroups.vue'
import WorkCalendar from '../views/WorkCalendar.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'Login', component: Login },
    { path: '/', name: 'Dashboard', component: Dashboard },
    { path: '/employees', name: 'Employees', component: Employees, meta: { requiresNotEmployee: true } },
    { path: '/shifts', name: 'Shifts', component: Shifts },
    { path: '/scheduling', name: 'Scheduling', component: Scheduling },
    { path: '/check', name: 'DailyCheck', component: DailyCheck },
    { path: '/leave', name: 'Leave', component: Leave },
    { path: '/holiday', name: 'HolidayBalance', component: HolidayBalance },
    { path: '/report', name: 'MonthlyReport', component: MonthlyReport, meta: { requiresNotEmployee: true } },
    { path: '/users', name: 'UserManagement', component: UserManagement, meta: { requiresAdminOrHr: true } },
    { path: '/logs', name: 'OperationLog', component: OperationLog, meta: { requiresAdminOrHr: true } },
    { path: '/flows', name: 'FlowCustomization', component: FlowCustomization, meta: { requiresAdminOrHr: true } },
    { path: '/leave-types', name: 'LeaveTypes', component: LeaveTypes, meta: { requiresAdminOrHr: true } },
    { path: '/overtime-policies', name: 'OvertimePolicies', component: OvertimePolicies, meta: { requiresAdminOrHr: true } },
    { path: '/overtime-conversions', name: 'OvertimeConversions', component: OvertimeConversions },
    { path: '/attendance-groups', name: 'AttendanceGroups', component: AttendanceGroups, meta: { requiresAdminOrHr: true } },
    { path: '/work-calendar', name: 'WorkCalendar', component: WorkCalendar, meta: { requiresAdminOrHr: true } },
  ],
})

/** 路由守卫：未登录去登录页；用户管理 / 操作日志 / 流程自定义 / 假期类型管理 / 加班策略仅管理员与人事可进（人事只读，写操作由后端拦）。加班转换处理只要求登录，后端按部门过滤。 */
router.beforeEach(async (to) => {
  const store = useAppStore()
  if (to.path === '/login') return true
  const ok = await store.ensureAuth()
  if (!ok) return '/login'
  if (to.meta.requiresAdminOrHr && !store.isAdmin && !store.isHr) return '/'
  if (to.meta.requiresAdmin && !store.isAdmin) return '/'
  if (to.meta.requiresNotEmployee && store.isEmployee) return '/'
  return true
})

export default router
