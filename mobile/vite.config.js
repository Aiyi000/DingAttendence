import { defineConfig } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'
// https://vitejs.dev/config/
export default defineConfig({
  plugins: [
    uni(),
  ],
  server: {
    // H5 调试用：与 PC 端 frontend/vite.config.js 一致，/api 代理到本地后端
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
