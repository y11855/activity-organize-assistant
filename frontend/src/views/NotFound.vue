<!-- 404 页面不存在提示页 -->
<script setup lang="ts">
// 本页无业务逻辑，仅作为路由未匹配时的兜底提示页
</script>

<template>
  <!-- 结果提示：说明页面不存在并提供返回首页入口 -->
  <el-result icon="warning" title="404" sub-title="页面不存在">
    <template #extra>
      <el-button type="primary" @click="$router.push('/')">返回首页</el-button>
    </template>
  </el-result>
</template>
