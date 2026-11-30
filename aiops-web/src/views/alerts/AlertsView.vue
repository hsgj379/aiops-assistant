<template>
  <div class="section-card">
    <el-result icon="info" title="故障告警管理" sub-title="后端暂未提供告警管理接口，当前为功能规划页，未展示任何业务数据。">
      <template #extra>
        <el-button type="primary" @click="$router.push('/ai/diagnose')">去故障诊断</el-button>
      </template>
    </el-result>
    <el-divider />
    <div class="muted" style="line-height:1.9">
      <p><strong>规划中的能力：</strong></p>
      <ul>
        <li>告警列表：从告警源（Prometheus Alertmanager / 自定义 webhook）同步告警记录</li>
        <li>告警详情与状态流转（待处理 / 处理中 / 已解决 / 已忽略）</li>
        <li>一键关联 AI 诊断：将告警上下文自动填入故障诊断表单</li>
        <li>告警与知识库的关联检索</li>
      </ul>
      <p><strong>当前状态：</strong>后端无对应 Controller 与数据表，前端未接入、未伪造数据。待后端实现告警接口后在此对接。</p>
    </div>
  </div>
</template>

<script setup lang="ts"></script>
