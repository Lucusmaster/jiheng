import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const proxyConfig = {
  '/api': {
    target: 'http://127.0.0.1:8080',
    changeOrigin: true
  },
  '/ws': {
    target: 'ws://127.0.0.1:8080',
    ws: true
  }
}

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: proxyConfig
  },
  preview: {
    port: 5173,
    proxy: proxyConfig
  }
})
