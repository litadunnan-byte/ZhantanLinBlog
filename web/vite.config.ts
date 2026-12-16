import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig(async ({ mode }) => {
  const path = loadEnv(mode, '.', 'BLOG_LOGIN_PATH').BLOG_LOGIN_PATH
  let digest = ''
  if (path) {
    if (!/^\/[a-f0-9]{32}\/[a-f0-9]{32}$/.test(path)) {
      throw new Error('BLOG_LOGIN_PATH 格式错误，请检查 web/.env.local')
    }
    const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(path))
    digest = Array.from(new Uint8Array(bytes), b => b.toString(16).padStart(2, '0')).join('')
  }
  return {
  define: { __LOGIN_DIGEST__: JSON.stringify(digest) },
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
  }
})
