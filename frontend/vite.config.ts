import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const { API_TARGET } = loadEnv(mode, '.', 'API_TARGET')
  return {
    plugins: [react()],
    server: {
      proxy: {
        '^/api(?:/|[?]|$)': {
          target: API_TARGET || 'http://localhost:8080',
          changeOrigin: true,
        },
      },
    },
  }
})
