// 接口基地址：与 PC 端一致，用相对路径 /api（H5 调试时走 vite 代理）。
// 注意：小程序运行时没有“代理”概念，真机联调前必须把这里改成后端公网域名
// （如 https://api.example.com），并把该域名加到钉钉小程序的安全域名里。
// 不要把任何密钥（AppKey / AppSecret）写在这里或任何前端代码里。
export const BASE_URL = '/api'

// 本地登录态 key：与 PC 端 localStorage 的 key 保持一致
export const TOKEN_KEY = 'attendance_token'
export const USER_KEY = 'attendance_user'
