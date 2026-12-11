<template>
  <view class="page login-page">
    <view class="brand">
      <view class="logo"><text class="logo-mark">✓</text></view>
      <text class="brand-title">考勤助手</text>
      <text class="brand-sub">钉钉免登，一键进入</text>
    </view>

    <view class="card login-card">
      <view v-if="status && status.startsWith('登录失败')" class="error-card">
        <text class="error-text">{{ status }}</text>
      </view>
      <text v-else-if="status" class="progress-text">{{ status }}</text>
      <button class="primary-btn" :disabled="loading" :loading="loading" @click="doLogin">钉钉免登登录</button>
      <text class="muted tip">如提示“接口不存在”，说明后端 POST /api/dingtalk/login 尚未部署（后端还没建好），不是小程序的问题。</text>
    </view>

    <text class="foot-note">使用钉钉账号免登 · 无需输入账号密码</text>
  </view>
</template>

<script setup>
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { api, getToken } from '../../utils/api.js'
import { TOKEN_KEY, USER_KEY } from '../../utils/config.js'
import { getAuthCode } from '../../utils/dingtalk.js'

const loading = ref(false)
const status = ref('')

onLoad(() => {
  // 已登录过直接进“我的申请”，不用重复免登
  if (getToken()) {
    uni.reLaunch({ url: '/pages/my/index' })
  }
})

async function doLogin() {
  if (loading.value) return
  loading.value = true
  try {
    status.value = '正在获取免登授权码…'
    // 免登 code：5 分钟有效、一次性使用，过期请重新点登录，不要重试旧 code
    const code = await getAuthCode()
    status.value = '正在换取登录会话…'
    // 后端接口（待建）：POST /api/dingtalk/login，入参 { code }，返回会话 token。
    // 返回体做兼容解析：{ token, user } / { tokenValue } / 裸 token 字符串都认。
    const res = await api('/dingtalk/login', { method: 'POST', body: { code } })
    const token = (res && (res.token || res.tokenValue || res.data?.token))
      || (typeof res === 'string' ? res : '')
    if (!token) throw new Error('后端未返回登录 token')
    uni.setStorageSync(TOKEN_KEY, token)
    const user = (res && (res.user || res.data?.user)) || null
    if (user) uni.setStorageSync(USER_KEY, user)
    uni.showToast({ title: '登录成功', icon: 'success' })
    uni.reLaunch({ url: '/pages/my/index' })
  } catch (e) {
    status.value = '登录失败：' + (e.message || '未知错误')
    uni.showToast({ title: '登录失败', icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page { display: flex; flex-direction: column; align-items: center; padding-top: 140rpx; }
.brand { display: flex; flex-direction: column; align-items: center; margin-bottom: 64rpx; }
.logo { width: 160rpx; height: 160rpx; border-radius: 50%; background: linear-gradient(135deg, #14b8a6, #0f766e); display: flex; align-items: center; justify-content: center; box-shadow: 0 12rpx 32rpx rgba(15, 118, 110, 0.35); margin-bottom: 32rpx; }
.logo-mark { color: #ffffff; font-size: 76rpx; font-weight: bold; line-height: 1; }
.brand-title { font-size: 56rpx; font-weight: bold; color: #111827; }
.brand-sub { font-size: 28rpx; color: #6b7280; margin-top: 14rpx; }
.login-card { width: calc(100% - 48rpx); box-sizing: border-box; display: flex; flex-direction: column; }
.error-card { background: #fef2f2; border: 2rpx solid #fecaca; border-radius: 16rpx; padding: 24rpx; margin-bottom: 28rpx; }
.error-text { font-size: 28rpx; color: #dc2626; line-height: 1.6; }
.progress-text { display: block; font-size: 28rpx; color: #b45309; margin-bottom: 24rpx; text-align: center; }
.tip { display: block; margin-top: 28rpx; text-align: center; }
.foot-note { font-size: 24rpx; color: #94a3b8; margin-top: 36rpx; }
</style>
