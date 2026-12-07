<!-- 根组件：仅承载 RouterView 路由出口 -->
<script setup lang="ts">
// 根组件不承载业务逻辑与布局：登录等公开页直接渲染自身，
// 登录后的页面由 router 指向 BasicLayout 提供侧边栏与顶栏，此处仅保留路由出口。
</script>

<template>
  <RouterView />
</template>
