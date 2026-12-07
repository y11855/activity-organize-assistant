// Vue 应用入口：挂载插件、路由与全局样式
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import piniaPluginPersist from 'pinia-plugin-persistedstate'
import ElementPlus from 'element-plus'
// Element Plus 中文语言包（分页、日期选择等内置文案）
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'

import App from './App.vue'
import router from './router'
// 全局样式（设计 token、主题色与通用布局），放在组件库样式之后以便覆盖
import './styles/index.scss'

const app = createApp(App)
// Pinia 实例单独创建，便于先注册持久化插件、再挂到应用上
const pinia = createPinia()
pinia.use(piniaPluginPersist)

// 全局注册 Element Plus 图标（菜单与页面中按名称使用）
for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

// 挂载顺序：先状态与路由（守卫中会用到 store），再挂组件库与全局配置
app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 挂载到 index.html 中的 #app 节点
app.mount('#app')
