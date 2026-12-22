import { defineConfig } from 'vitest/config'
import { loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { fileURLToPath, URL } from 'node:url'
import { existsSync, readdirSync } from 'node:fs'


function collectElementPlusStyleEntries(): string[] {
  const dir = fileURLToPath(new URL('./node_modules/element-plus/es/components', import.meta.url))

  if (!existsSync(dir)) {
    return []
  }
  return readdirSync(dir)
    .filter((name) => existsSync(`${dir}/${name}/style/css.mjs`))
    .map((name) => `element-plus/es/components/${name}/style/css`)
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')

  const cdnBase = process.env.VITE_CDN_BASE || env.VITE_CDN_BASE || '/'
  return {
    base: cdnBase,
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url))
      }
    },
    plugins: [
      vue(),
      AutoImport({
        imports: ['vue', 'vue-router', 'pinia'],
        resolvers: [ElementPlusResolver()],
        dts: 'src/types/auto-imports.d.ts'
      }),
      Components({
        resolvers: [ElementPlusResolver()],
        dts: 'src/types/components.d.ts'
      })
    ],
    server: {

      host: '::',
      port: 5173,
      proxy: {
        '/api': {
          target: env.VITE_API_BASE_URL || 'http://localhost:8080',
          changeOrigin: true,
          // 聊天 WebSocket 走 /api/ws/chat，开发环境需要代理 Upgrade
          ws: true
        }
      }
    },

    optimizeDeps: {
      include: ['element-plus/es', ...collectElementPlusStyleEntries()]
    },
    build: {
      outDir: 'dist',
      sourcemap: false,
      modulePreload: false,
      cssCodeSplit: false,
      rollupOptions: {
        output: {
          manualChunks: {
            vue: ['vue', 'vue-router', 'pinia'],
            element: ['element-plus', '@element-plus/icons-vue']
          }
        }
      }
    },
    // 单元测试：jsdom 提供浏览器环境，覆盖率统计工具函数、基础组件、状态、请求封装与路由守卫
    test: {
      environment: 'jsdom',
      include: ['src/**/*.spec.ts'],
      setupFiles: ['./src/test/setup.ts'],
      restoreMocks: true,
      server: { deps: { inline: ['element-plus'] } },
      coverage: {
        provider: 'v8',
        reporter: ['text', 'html'],
        reportsDirectory: 'coverage',
        include: [
          'src/utils/**/*.ts',
          'src/components/**/*.vue',
          'src/stores/**/*.ts',
          'src/api/request.ts',
          'src/router/**/*.ts'
        ],
        exclude: ['src/**/*.spec.ts']
      }
    }
  }
})