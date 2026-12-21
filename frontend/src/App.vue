<template>
  <div class="layout">
    <aside class="sidebar">
      <div class="brand">
        <h1>排班考勤管理系统</h1>
        <p>**</p>
      </div>
      <nav v-if="store.isLoggedIn">
        <RouterLink to="/">仪表盘</RouterLink>
        <RouterLink v-if="!store.isEmployee" to="/employees">人员管理</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/attendance-groups">考勤组管理</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/work-calendar">节假日历</RouterLink>
        <RouterLink v-if="!store.isEmployee" to="/shifts">班次管理</RouterLink>
        <RouterLink to="/scheduling">{{ store.isEmployee ? '我的排班' : '排班管理' }}</RouterLink>
        <RouterLink to="/check">每日核对</RouterLink>
        <RouterLink to="/leave">审批申请</RouterLink>
        <RouterLink to="/holiday">假期余额</RouterLink>
        <RouterLink v-if="!store.isEmployee" to="/report">月度报表</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/logs">操作日志</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/users">用户管理</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/flows">流程自定义</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/leave-types">假期类型管理</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr" to="/overtime-policies">加班策略</RouterLink>
        <RouterLink v-if="store.isAdmin || store.isHr || store.isDeptManager" to="/overtime-conversions">加班转换处理</RouterLink>
      </nav>
      <div v-if="store.isLoggedIn" class="userbox">
        <div class="bell-wrap">
          <button class="bell" @click="toggleNotifs">通知 <span v-if="unreadCount" class="badge">{{ unreadCount }}</span></button>
          <div v-if="showNotifs" class="notif-panel">
            <div class="notif-head"><b>通知</b><button @click="markAllRead">全部已读</button></div>
            <div v-if="!notifs.length" class="muted" style="padding: 8px">暂无通知</div>
            <div v-for="n in notifs" :key="n.id" class="notif-item" :class="{ unread: !n.readFlag }" @click="markRead(n)">
              <b>{{ n.title }}</b>
              <div>{{ n.content }}</div>
              <span class="muted">{{ n.createdAt }}</span>
            </div>
          </div>
        </div>
        <span>{{ store.user.displayName }}（{{ store.user.roleLabel }}<span v-if="store.user.department"> · {{ store.user.department }}</span>）</span>
        <button @click="logout">退出登录</button>
      </div>
    </aside>
    <main><RouterView /></main>
  </div>
</template>
<script setup>
import { ref, watch, onUnmounted } from 'vue'
import { useAppStore } from './stores/app.js'
import { useRouter } from 'vue-router'
import { api } from './api.js'
const store = useAppStore()
const router = useRouter()
async function logout() { await store.logout(); router.push('/login') }

// ---- 站内通知（钉钉同步失败时发给管理员与人事的 SYSTEM 通知） ----
const unreadCount = ref(0)
const notifs = ref([])
const showNotifs = ref(false)
async function loadNotifs() {
  try {
    const c = await api('/api/notifications/unread-count')
    unreadCount.value = c.unreadCount || 0
    notifs.value = await api('/api/notifications?limit=20')
  } catch { /* 未登录时忽略 */ }
}
async function toggleNotifs() {
  showNotifs.value = !showNotifs.value
  if (showNotifs.value) await loadNotifs()
}
async function markRead(n) {
  if (!n.readFlag) { await api(`/api/notifications/${n.id}/read`, { method: 'POST' }); await loadNotifs() }
}
async function markAllRead() {
  await api('/api/notifications/read-all', { method: 'POST' })
  await loadNotifs()
}
watch(() => store.isLoggedIn, v => { if (v) loadNotifs() }, { immediate: true })
const poll = setInterval(() => { if (store.isLoggedIn) loadNotifs() }, 60000)
onUnmounted(() => clearInterval(poll))
</script>
<style>
/* 外观与 Space 预览对齐（2026-12-06）：左侧 220px 边栏导航 + 青色主题（#0f766e / #f4f6f8 / #e6f4f1）。 */
body { margin: 0; font-family: system-ui, "PingFang SC", "Microsoft YaHei", sans-serif; background: #f4f6f8; color: #1f2937; }
.layout { display: flex; min-height: 100vh; }
.sidebar { width: 220px; flex-shrink: 0; position: sticky; top: 0; height: 100vh; background: #fff; border-right: 1px solid #e5e7eb; display: flex; flex-direction: column; padding: 20px 14px; }
.brand h1 { margin: 0; font-size: 19px; color: #0f766e; }
.brand p { color: #6b7280; margin: 6px 0 0; font-size: 12px; }
.sidebar nav { display: flex; flex-direction: column; gap: 6px; margin: 18px 0; flex: 1; overflow-y: auto; }
.sidebar nav a { padding: 9px 12px; border-radius: 8px; color: #374151; text-decoration: none; }
.sidebar nav a:hover:not(.router-link-active) { background: #e6f4f1; }
.sidebar nav a.router-link-active { background: #0f766e; color: #fff; }
.userbox { border-top: 1px solid #e5e7eb; padding-top: 12px; font-size: 13px; display: flex; flex-direction: column; gap: 8px; align-items: flex-start; }
main { flex: 1; min-width: 0; padding: 20px; max-width: 1240px; }
.card { background: #fff; border: 1px solid #e5e7eb; border-radius: 12px; padding: 18px; margin-bottom: 16px; }
button { padding: 8px 16px; border: 1px solid #d1d5db; border-radius: 8px; background: #f9fafb; cursor: pointer; }
button.primary { background: #0f766e; color: #fff; border-color: #0f766e; }
button:disabled { opacity: .5; cursor: default; }
input, select { padding: 8px 10px; border: 1px solid #d1d5db; border-radius: 8px; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 8px; border-bottom: 1px solid #f3f4f6; font-size: 14px; }
.row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; margin-bottom: 10px; }
.msg { color: #0f766e; } .bad { color: #dc2626; } .good { color: #059669; }
label { display: flex; flex-direction: column; gap: 4px; font-size: 13px; color: #6b7280; }
.bell-wrap { position: relative; }
.bell { position: relative; }
.badge { display: inline-block; min-width: 18px; padding: 0 5px; border-radius: 9px; background: #dc2626; color: #fff; font-size: 12px; line-height: 18px; text-align: center; }
.notif-panel { position: absolute; left: 0; top: 40px; width: 360px; max-height: 420px; overflow: auto; background: #fff; border: 1px solid #e5e7eb; border-radius: 12px; box-shadow: 0 8px 24px rgba(0,0,0,.12); z-index: 50; text-align: left; }
.notif-head { display: flex; justify-content: space-between; align-items: center; padding: 10px 12px; border-bottom: 1px solid #f3f4f6; }
.notif-item { padding: 10px 12px; border-bottom: 1px solid #f3f4f6; cursor: pointer; font-size: 13px; }
.notif-item.unread { background: #e6f4f1; }
.notif-item .muted { font-size: 12px; }
/* 窄屏（<=760px）：边栏收起为顶部横向导航，与 Space 预览一致。 */
@media (max-width: 760px) {
  .layout { flex-direction: column; }
  .sidebar { width: 100%; height: auto; position: static; padding: 12px; }
  .sidebar nav { flex-direction: row; flex-wrap: wrap; margin: 10px 0; }
  .userbox { flex-direction: row; flex-wrap: wrap; align-items: center; }
  main { padding: 12px; }
  .notif-panel { width: calc(100vw - 24px); }
}
</style>
