import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      // 127.0.0.1, not localhost: the backend listens on IPv4 loopback only, and Node may resolve localhost to ::1
      '/api': 'http://127.0.0.1:8080',
    },
  },
})
