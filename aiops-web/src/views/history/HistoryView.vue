<template>
  <div class="section-card">
    <el-result icon="info" title="诊断历史" sub-title="后端暂未提供诊断历史记录接口，当前为功能规划页，未展示任何历史数据。">
      <template #extra>
        <el-button type="primary" @click="$router.push('/ai/diagnose')">发起新诊断</el-button>
      </template>
    </el-result>
    <el-divider />
    <div class="muted" style="line-height:1.9">
      <p><strong>缺失的后端能力：</strong></p>
      <ul>
        <li>诊断记录持久化：当前 /api/ai/diagnose 为无状态接口，响应不写库</li>
        <li>历史列表查询接口（分页）</li>
        <li>历史详情回看接口</li>
        <li>历史记录与用户的归属隔离</li>
      </ul>
      <p><strong>前端处理：</strong>严格遵循"不伪造业务数据"原则，未生成任何假历史。待后端新增诊断历史表与接口后，在此处接入真实列表、分页与详情回看。</p>
    </div>
  </div>
</template>

<script setup lang="ts"></script>
