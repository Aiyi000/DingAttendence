import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import router from './router/index.js'
import App from './App.vue'
import './style.css'

// Element Plus 采用全量引入（app.use(ElementPlus) + 全局样式），
// 原因：项目规模小、组件用到表格/表单/弹窗/分页/消息等多数类型，全量引入简单直接，
// 构建体积可接受；如后续需优化体积再改为按需引入（unplugin-vue-components）。
createApp(App).use(createPinia()).use(router).use(ElementPlus).mount('#app')
