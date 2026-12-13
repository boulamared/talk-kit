import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

const api = {
  '/api': 'http://127.0.0.1:8080',
  // keeps the Host header (the short form rewrites it): /mcp compares it to the browser's Origin
  '/mcp': { target: 'http://127.0.0.1:8080', changeOrigin: false },
}

export default defineConfig({
  plugins: [react()],
  server: { port: 5173, strictPort: true, proxy: api },
})
