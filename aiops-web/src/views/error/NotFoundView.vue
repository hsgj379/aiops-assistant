<template>
  <div class="nf-page">
    <el-result icon="warning" title="404" sub-title="页面不存在或已被移除">
      <template #extra>
        <el-button type="primary" @click="$router.push('/')">返回工作台</el-button>
      </template>
    </el-result>
  </div>
</template>

<script setup lang="ts"></script>

<style scoped>
.nf-page {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--aiops-bg);
}
</style>
