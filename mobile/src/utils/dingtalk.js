// 钉钉免登：只在 MP-DINGTALK（钉钉小程序）下可用。
// #ifdef MP-DINGTALK
import dd from 'gdt-jsapi'
// #endif

/**
 * 调钉钉免登拿授权码 code（5 分钟有效、一次性使用）。
 * 小程序已绑定应用/企业，corpId 可不传。
 * code 绝不能只在前端校验：必须发给后端 POST /api/dingtalk/login，
 * 由后端用应用 token 换 userid（见方案 §3.4）。
 */
export function getAuthCode() {
  return new Promise((resolve, reject) => {
    // #ifdef MP-DINGTALK
    dd.getAuthCode({
      success: (res) => {
        const code = res.code || res.authCode
        if (code) resolve(code)
        else reject(new Error('未拿到免登授权码'))
      },
      fail: (err) => reject(new Error((err && (err.errorMessage || err.error)) || '获取免登授权码失败')),
    })
    // #endif
    // #ifndef MP-DINGTALK
    reject(new Error('当前不是钉钉小程序环境，无法免登'))
    // #endif
  })
}
