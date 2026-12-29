import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// Another page must not be able to load this app in a hidden frame and trick a click on an order button.
const headers = { 'X-Frame-Options': 'DENY', 'Content-Security-Policy': "frame-ancestors 'none'" }

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    headers,
    proxy: {
      // 127.0.0.1, not localhost: the backend listens on IPv4 loopback only, and Node may resolve localhost to ::1
      // xfwd: tells the backend who is calling, so it can refuse trading from other computers
      '/api': { target: 'http://127.0.0.1:8080', changeOrigin: true, xfwd: true },
    },
  },
  preview: { headers },
})
