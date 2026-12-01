import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const proxy = {
  '/api': {
    target: process.env.SMARTSHOP_API_URL || 'http://127.0.0.1:8080',
    changeOrigin: true,
    proxyTimeout: 75_000,
  },
}

export default defineConfig({
  plugins: [vue()],
  server: { proxy },
  preview: { proxy },
})
