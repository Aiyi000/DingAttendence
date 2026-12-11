<script>
import { TOKEN_KEY } from './utils/config.js'
export default {
  onLaunch: function () {
    // 启动时检查登录态：有 token 直接进“我的申请”，没有则停在登录页走钉钉免登
    const token = uni.getStorageSync(TOKEN_KEY)
    if (token) {
      uni.reLaunch({ url: '/pages/my/index' })
    }
  },
  onShow: function () {},
  onHide: function () {},
}
</script>

<style>
/* 每个页面公共css：与 PC 端一致的青色主题，大字号、大按钮，适配手机 */
page {
  background-color: #f1f5f9;
  font-size: 32rpx;
  color: #1f2937;
}

/* 卡片：白底、圆角 24rpx、柔和阴影 */
.card {
  background: #ffffff;
  border-radius: 24rpx;
  padding: 28rpx;
  margin: 24rpx;
  box-shadow: 0 4rpx 24rpx rgba(15, 23, 42, 0.06);
}

.muted {
  color: #6b7280;
  font-size: 26rpx;
  line-height: 1.6;
}

/* 主按钮：青色大按钮，胶囊圆角 */
.primary-btn {
  background-color: #0f766e;
  color: #ffffff;
  font-size: 34rpx;
  height: 96rpx;
  line-height: 96rpx;
  border-radius: 48rpx;
}
/* 描边按钮：白底青字青边 / 白底红字红边 */
.plain-btn {
  background: #ffffff;
  color: #0f766e;
  font-size: 32rpx;
  height: 96rpx;
  line-height: 96rpx;
  border-radius: 48rpx;
  border: 2rpx solid #0f766e;
}
.danger-outline-btn {
  background: #ffffff;
  color: #dc2626;
  font-size: 34rpx;
  height: 96rpx;
  line-height: 96rpx;
  border-radius: 48rpx;
  border: 2rpx solid #dc2626;
}
/* 小程序 button 自带 ::after 边框，去掉它 */
.primary-btn::after, .plain-btn::after, .danger-outline-btn::after { border: none; }

/* 页面顶部标题区：页面名 + 一句说明 */
.page-head { padding: 36rpx 28rpx 4rpx; }
.page-title { display: block; font-size: 36rpx; font-weight: bold; color: #111827; }
.page-sub { display: block; font-size: 26rpx; color: #6b7280; margin-top: 10rpx; }

/* 状态标签：待审批橙 / 已通过绿 / 已驳回红 / 已撤销灰 */
.status-tag { font-size: 24rpx; line-height: 1; padding: 10rpx 18rpx; border-radius: 999rpx; }
.st-pending { background: #fff7ed; color: #ea580c; }
.st-approved { background: #f0fdf4; color: #16a34a; }
.st-rejected { background: #fef2f2; color: #dc2626; }
.st-cancelled { background: #f1f5f9; color: #64748b; }
.st-default { background: #f1f5f9; color: #64748b; }

/* 类型小标签：浅青底 + 青字 */
.type-chip { font-size: 26rpx; color: #0f766e; background: #f0fdfa; padding: 8rpx 16rpx; border-radius: 999rpx; }

.section-title { display: block; font-size: 32rpx; font-weight: bold; margin-bottom: 16rpx; }

/* 空状态：纯 CSS 文档图标 + 文案 */
.empty-state { display: flex; flex-direction: column; align-items: center; padding: 64rpx 28rpx; }
.empty-icon { width: 120rpx; height: 120rpx; border-radius: 50%; background: #eef2f7; display: flex; align-items: center; justify-content: center; margin-bottom: 24rpx; }
.empty-title { font-size: 30rpx; color: #475569; }
.empty-sub { font-size: 26rpx; color: #94a3b8; margin-top: 10rpx; }
.doc { width: 56rpx; height: 70rpx; border: 4rpx solid #94a3b8; border-radius: 8rpx; padding: 14rpx 10rpx; box-sizing: border-box; }
.doc-line { height: 5rpx; background: #94a3b8; border-radius: 3rpx; margin-bottom: 10rpx; }
.doc-line.short { width: 60%; }

/* 加载中：旋转圆环 + 文案 */
.loading-box { display: flex; flex-direction: column; align-items: center; padding: 64rpx 0; }
.loading-box .muted { margin-top: 20rpx; }
.spinner { width: 56rpx; height: 56rpx; border-radius: 50%; border: 6rpx solid #ccfbf1; border-top-color: #0f766e; animation: spin 0.9s linear infinite; }
@keyframes spin { from { transform: rotate(0deg); } to { transform: rotate(360deg); } }
</style>
