import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const orderPort = env.ORDER_HOST_PORT || '18080'
  const proxy = {
    '/api/health/orders': {
      target: `http://127.0.0.1:${orderPort}`,
      rewrite: () => '/operations/health',
    },
    '/api/health/inventory': {
      target: 'http://127.0.0.1:8083',
      rewrite: () => '/operations/health',
    },
    '/api/health/payments': {
      target: 'http://127.0.0.1:8084',
      rewrite: () => '/operations/health',
    },
    '/api/orders': {
      target: `http://127.0.0.1:${orderPort}`,
      rewrite: (path: string) => path.replace(/^\/api/, ''),
    },
    '/api/inventory': {
      target: 'http://127.0.0.1:8083',
      rewrite: (path: string) => path.replace(/^\/api/, ''),
    },
    '/api/payments': {
      target: 'http://127.0.0.1:8084',
      rewrite: (path: string) => path.replace(/^\/api/, ''),
    },
  }
  return {
    plugins: [react(), tailwindcss()],
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    server: { host: '127.0.0.1', proxy },
    preview: { host: '127.0.0.1', proxy },
  }
})
