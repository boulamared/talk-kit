import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// the server's and this dev server's ports (scripts/talk.sh picks free ones)
const env = (globalThis as { process?: { env: Record<string, string | undefined> } }).process?.env ?? {}
const backend = `http://127.0.0.1:${env.PORT ?? 8080}`

const api = {
  '/api': backend,
  // keeps the Host header (the short form rewrites it): /mcp compares it to the browser's Origin
  '/mcp': { target: backend, changeOrigin: false },
}

export default defineConfig({
  plugins: [react()],
  server: { port: Number(env.DEV_PORT ?? 5173), strictPort: true, proxy: api },
})
