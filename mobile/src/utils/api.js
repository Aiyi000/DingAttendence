import { BASE_URL, TOKEN_KEY, USER_KEY } from './config.js'

export function getToken() { return uni.getStorageSync(TOKEN_KEY) || '' }

/** 当前登录用户（登录时存下的 { token, user } 里的 user，含 role / department）。 */
export function getUser() {
  try { return uni.getStorageSync(USER_KEY) || null } catch { return null }
}

/**
 * 请求封装：思路照搬 PC 端 frontend/src/api.js，只是把 fetch 换成 uni.request、
 * localStorage 换成 uni.setStorageSync / getStorageSync。
 * - token 放在 `satoken` 请求头里发裸 token（Sa-Token 1.44 不剥离 "Bearer " 前缀，PC 端同款写法）
 * - 401：登录过期或未登录，清掉本地登录态，回登录页
 * - 非 2xx：抛错，错误信息为后端返回的文本
 * - 空响应：返回 null
 */
export function api(path, options = {}) {
  const headers = { 'Content-Type': 'application/json' }
  const token = getToken()
  if (token) headers['satoken'] = token
  return new Promise((resolve, reject) => {
    uni.request({
      url: BASE_URL + path,
      method: options.method || 'GET',
      header: { ...headers, ...(options.headers || {}) },
      data: options.body,
      success: (res) => {
        if (res.statusCode === 401) {
          uni.removeStorageSync(TOKEN_KEY)
          uni.removeStorageSync(USER_KEY)
          uni.reLaunch({ url: '/pages/login/index' })
          reject(new Error('未登录或登录已过期，请重新登录'))
          return
        }
        if (res.statusCode < 200 || res.statusCode >= 300) {
          const msg = typeof res.data === 'string'
            ? res.data
            : (res.data && (res.data.msg || res.data.message)) || `请求失败（${res.statusCode}）`
          reject(new Error(msg))
          return
        }
        resolve(res.data === undefined || res.data === '' ? null : res.data)
      },
      fail: (err) => reject(new Error((err && err.errMsg) || '网络请求失败')),
    })
  })
}

// 本地日期 YYYY-MM-DD。不能用 toISOString()：那是 UTC 时间，东八区凌晨 0–8 点会返回昨天。
export function today(offsetDays = 0) {
  const d = new Date()
  d.setDate(d.getDate() + offsetDays)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}
