// Vite 构建配置：开发代理、CDN base、Element Plus 自动导入、分包
// 同时承载 Vitest 单元测试配置（test 段），构建时该段被忽略
import { defineConfig } from 'vitest/config'
import { loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { fileURLToPath, URL } from 'node:url'
import { existsSync, readdirSync } from 'node:fs'

/**
 * 枚举 Element Plus 全部组件样式入口（element-plus/es/components/xxx/style/css）。
 *
 * 这些入口由 unplugin-vue-components 在编译期按页面动态注入，Vite 启动时的依赖扫描看不到它们。
 * 于是每打开一个用到新组件的页面，Vite 才发现一个新依赖，重新预构建并强制整页刷新，
 * 表现就是「点菜单卡很久、偶尔跳转失败」。这里在启动时一次性全部预构建，杜绝运行期重载。
 */
function collectElementPlusStyleEntries(): string[] {
  const dir = fileURLToPath(new URL('./node_modules/element-plus/es/components', import.meta.url))
  // 依赖尚未安装时（如首次 clone 后还没 npm install）返回空数组，不让配置加载失败
  if (!existsSync(dir)) {
    return []
  }
  return readdirSync(dir)
    .filter((name) => existsSync(`${dir}/${name}/style/css.mjs`))
    .map((name) => `element-plus/es/components/${name}/style/css`)
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  // CDN 地址：配置后打包产物中的 js/css/图片会引用 CDN 域名，留空则走同域
  // 【答辩·CDN】base 是 Vite 的"资源前缀"，构建时会被拼到 index.html 所有 script/link 前面。
  // 【答辩·CDN】优先级：命令行环境变量 > .env 文件 > 兜底 '/'，所以同一份源码能"同域/CDN"两种部署，不用改代码。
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
      // '::' 是双栈监听（IPv6 + IPv4）。原来写 '0.0.0.0' 只听 IPv4，
      // 而 Windows 解析 localhost 优先返回 ::1，浏览器会先连 IPv6 失败、
      // 等约 2 秒超时才回退 IPv4，导致每个请求都慢 2 秒、切页面极卡。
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
    // 依赖预构建：把 Element Plus 全部组件样式入口在启动时一次性打包，
    // 避免运行期逐个发现新依赖触发重新预构建 + 整页刷新。
    optimizeDeps: {
      include: ['element-plus/es', ...collectElementPlusStyleEntries()]
    },
    build: {
      outDir: 'dist',
      sourcemap: false,
      // 关闭 modulepreload：预热用的 link 与真实 import 的 CORS 模式不一致时，
      // 浏览器不复用预加载结果，同一个文件会被下载两次（实测每个懒加载依赖都重复）
      modulePreload: false,
      // 合并 CSS：Element Plus 按组件拆分会生成十几个 2~3KB 的小 css，
      // 3G 下每个都要一次独立往返（实测每个耗时 2.5 秒左右），合成一个文件更快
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
      // Element Plus 组件自带 css 引入，需交给 Vite 处理而不是被 Node 直接加载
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
