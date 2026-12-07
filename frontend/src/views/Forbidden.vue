<!-- 403 无权限提示页 -->
<script setup lang="ts">
// 本页无业务逻辑，仅作为路由守卫拦截无权限访问后的提示页
</script>

<template>
  <!-- 结果提示：说明无权限原因并提供返回首页入口 -->
  <el-result icon="error" title="403" sub-title="无权限访问该页面，请联系管理员分配权限">
    <template #extra>
      <el-button type="primary" @click="$router.push('/')">返回首页</el-button>
    </template>
  </el-result>
</template>
