import react from '@vitejs/plugin-react'
import { resolve } from 'node:path'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      // 开发态前端 5173，后端 8080；只代理 /api，静态资源由 Vite 自己出
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
  build: {
    // 生产态直接产出到后端静态目录，一个 jar 提供页面 + 接口
    outDir: resolve(__dirname, '../backend/src/main/resources/static'),
    // 该目录是构建产物，必须清空，否则会残留上一个版本的 hash 资源
    emptyOutDir: true,
    sourcemap: false,
  },
  test: {
    environment: 'jsdom',
    globals: true,
    clearMocks: true,
    setupFiles: ['./src/test/setup.ts'],
    css: false,
  },
})
