// Vitest 全局测试环境：注册图标，补充 jsdom 缺失的浏览器 API
import { config } from '@vue/test-utils'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import type { App } from 'vue'

/** jsdom 没有 ResizeObserver，Element Plus 的部分组件会用到 */
class ResizeObserverStub {
  observe() {}

  unobserve() {}

  disconnect() {}
}

if (!('ResizeObserver' in globalThis)) {
  globalThis.ResizeObserver = ResizeObserverStub as unknown as typeof ResizeObserver
}

/** jsdom 没有 matchMedia，部分响应式逻辑会调用 */
if (!window.matchMedia) {
  window.matchMedia = ((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false
  })) as unknown as typeof window.matchMedia
}

/** 图标在 main.ts 中通过 app.component 全局注册，测试环境同样注册一遍 */
const iconPlugin = {
  install(app: App) {
    for (const [name, component] of Object.entries(ElementPlusIconsVue)) {
      app.component(name, component)
    }
  }
}

config.global.plugins = [iconPlugin]
