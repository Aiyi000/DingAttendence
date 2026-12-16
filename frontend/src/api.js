export function getToken() { return localStorage.getItem('attendance_token') || '' }

export async function api(path, options = {}) {
  const headers = { 'Content-Type': 'application/json' }
  const token = getToken()
  // Sa-Token 1.44 不剥离 "Bearer " 前缀：后端 token 名为 satoken，直接发裸 token
  if (token) headers['satoken'] = token
  const res = await fetch(path, {
    ...options,
    headers: { ...headers, ...(options.headers || {}) },
    body: options.body ? JSON.stringify(options.body) : undefined,
  })
  if (res.status === 401) {
    // 登录过期或未登录：清掉本地登录态，回登录页（已在登录页时不跳转）
    localStorage.removeItem('attendance_token')
    localStorage.removeItem('attendance_user')
    if (!location.pathname.startsWith('/login')) location.href = '/login'
    throw new Error('未登录或登录已过期，请重新登录')
  }
  if (!res.ok) throw new Error(await res.text())
  const text = await res.text()
  return text ? JSON.parse(text) : null
}
// 本地日期 YYYY-MM-DD。不能用 toISOString()：那是 UTC 时间，东八区凌晨 0–8 点会返回昨天。
export function today(offsetDays = 0) {
  const d = new Date()
  d.setDate(d.getDate() + offsetDays)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}
export const currentMonth = () => today().slice(0, 7)
