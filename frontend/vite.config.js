import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        // Preserve the browser-facing Host so Spring sees a same-origin request.
        changeOrigin: false
      }
    }
  }
})
