<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAppStore } from '../stores/app.js'
import { api } from '../api.js'

const store = useAppStore()
const router = useRouter()
const route = useRoute()
const form = reactive({ username: '', password: '' })
const busy = ref(false)
const dingBusy = ref(false)

/** 钉钉扫码登录回跳处理：钉钉回调后端后带 oauth_code + state 跳回 /login?oauth_code=...。 */
onMounted(async () => {
  const oauthCode = route.query.oauth_code
  const oauthError = route.query.oauth_error
  const backState = route.query.state
  if (oauthError) {
    ElMessage.error('钉钉扫码登录失败：' + oauthError)
    router.replace('/login')
    return
  }
  if (!oauthCode) return
  // state 比对：扫码前存在 sessionStorage 里的那份，防 CSRF；对不上就拒绝。
  const savedState = sessionStorage.getItem('dingtalk_oauth_state')
  sessionStorage.removeItem('dingtalk_oauth_state')
  if (!savedState || savedState !== backState) {
    ElMessage.error('钉钉扫码登录失败：state 校验不通过，请重新扫码')
    router.replace('/login')
    return
  }
  dingBusy.value = true
  try {
    const r = await api('/api/dingtalk/oauth2/token', { method: 'POST', body: { code: oauthCode } })
    store.applyLogin(r)
    ElMessage.success('钉钉扫码登录成功')
    router.push('/')
  } catch (e) {
    ElMessage.error('钉钉扫码登录失败：' + (e.message || '请重新扫码'))
    router.replace('/login')
  } finally {
    dingBusy.value = false
  }
})

/** 点“钉钉扫码登录”：先向后端拿授权地址（含 state），存好 state 再整页跳过去扫码。 */
async function dingLogin() {
  dingBusy.value = true
  try {
    const r = await api('/api/dingtalk/oauth2/authorize-url')
    sessionStorage.setItem('dingtalk_oauth_state', r.state)
    window.location.href = r.url
  } catch (e) {
    ElMessage.error('拉起钉钉扫码失败：' + (e.message || '请稍后重试'))
  } finally {
    dingBusy.value = false
  }
}

/** 演示账号（仅演示用）：点一下自动填好用户名和密码。 */
const demoAccounts = [
  { username: 'admin', password: 'admin123', label: '管理员 admin（全部数据可看可改）' },
  { username: 'hr', password: 'hr123', label: '人事 hr（全部数据可看，班次可改）' },
  { username: 'techmgr', password: 'tech123', label: '技术部负责人 techmgr（仅技术部可看可改）' },
  { username: 'hrmgr', password: 'hrmgr123', label: '人事部负责人 hrmgr（仅人事部可看可改）' },
  { username: 'finmgr', password: 'fin123', label: '财务部负责人 finmgr（仅财务部可看可改）' },
]
function pick(a) { form.username = a.username; form.password = a.password }
async function submit() {
  if (!form.username || !form.password) { ElMessage.warning('请输入用户名和密码'); return }
  busy.value = true
  try {
    await store.login(form.username, form.password)
    ElMessage.success('登录成功')
    router.push('/')
  } catch (e) {
    ElMessage.error('登录失败：' + (e.message || '用户名或密码错误'))
  } finally { busy.value = false }
}
</script>
<template>
  <div class="card login">
    <h2>登录</h2>
    <p>请用管理员分配的账号登录。首次使用可先点下面的演示账号体验（演示账号仅供试用，上线前务必改密码）。</p>
    <el-form :model="form" label-width="64px" @submit.prevent="submit">
      <el-form-item label="用户名">
        <el-input v-model="form.username" autocomplete="username" placeholder="如 admin" />
      </el-form-item>
      <el-form-item label="密码">
        <el-input v-model="form.password" type="password" autocomplete="current-password" placeholder="密码" show-password @keyup.enter="submit" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="busy" @click="submit">{{ busy ? '登录中…' : '登录' }}</el-button>
      </el-form-item>
    </el-form>
    <h3>演示账号（点一下自动填好）</h3>
    <div class="row">
      <el-button v-for="a in demoAccounts" :key="a.username" @click="pick(a)">{{ a.label }}</el-button>
    </div>
    <el-divider>或</el-divider>
    <el-button type="success" plain :loading="dingBusy" style="width: 100%" @click="dingLogin">
      {{ dingBusy ? '正在跳转…' : '钉钉扫码登录' }}
    </el-button>
    <p class="muted">用钉钉 App 扫码登录（需管理员先在钉钉应用里配好回调域名与 Contact.User.Read 权限）。</p>
  </div>
</template>
<style scoped>
.login { max-width: 640px; margin: 40px auto; }
</style>
