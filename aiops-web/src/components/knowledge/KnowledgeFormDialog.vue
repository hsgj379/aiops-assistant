<template>
  <el-dialog v-model="visible" :title="isEdit ? '编辑知识库' : '新建知识库'" width="640px" @close="onClose">
    <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
      <el-form-item label="标题" prop="title">
        <el-input v-model="form.title" placeholder="知识库标题" maxlength="256" show-word-limit />
      </el-form-item>
      <el-form-item label="描述" prop="description">
        <el-input v-model="form.description" type="textarea" :rows="2" placeholder="可选，简要描述" maxlength="1024" show-word-limit />
      </el-form-item>
      <el-form-item label="分类" prop="category">
        <el-input v-model="form.category" placeholder="如 runbook / postmortem / faq" maxlength="64" />
      </el-form-item>
      <el-form-item label="正文" prop="content">
        <el-input v-model="form.content" type="textarea" :rows="8" placeholder="支持 Markdown 语法" maxlength="100000" show-word-limit />
        <div class="muted" style="margin-top:4px">可在详情页使用分屏编辑器与实时预览</div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="loading" @click="onSubmit">保存</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createKnowledgeBase, updateKnowledgeBase } from '@/api/knowledge'
import type { KnowledgeBaseDetail } from '@/types/api'

const props = defineProps<{
  modelValue: boolean
  editing?: KnowledgeBaseDetail | null
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'saved', detail: KnowledgeBaseDetail): void
}>()

const formRef = ref<FormInstance>()
const loading = ref(false)
const isEdit = ref(false)
const editingId = ref<number | null>(null)

const form = reactive({
  title: '',
  description: '',
  category: '',
  content: ''
})

const rules: FormRules = {
  title: [{ required: true, message: '请输入标题', trigger: 'blur' }],
  content: [{ required: true, message: '请输入正文内容', trigger: 'blur' }]
}

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      if (props.editing) {
        isEdit.value = true
        editingId.value = props.editing.id
        form.title = props.editing.title || ''
        form.description = props.editing.description || ''
        form.category = props.editing.category || ''
        form.content = props.editing.content || ''
      } else {
        isEdit.value = false
        editingId.value = null
        form.title = ''
        form.description = ''
        form.category = ''
        form.content = ''
      }
    }
  }
)

function onClose() {
  formRef.value?.resetFields()
}

async function onSubmit() {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  // 显式兜底：标题/正文为空时不提交，避免表单校验在特殊运行环境下被绕过
  if (!form.title.trim() || !form.content.trim()) {
    ElMessage.warning('请填写标题与正文内容')
    return
  }
  loading.value = true
  try {
    const payload = {
      title: form.title,
      description: form.description || undefined,
      category: form.category || undefined,
      content: form.content
    }
    const detail = isEdit.value && editingId.value
      ? await updateKnowledgeBase(editingId.value, payload)
      : await createKnowledgeBase(payload)
    ElMessage.success(isEdit.value ? '保存成功' : '创建成功')
    visible.value = false
    emit('saved', detail)
  } catch (e) {
    ElMessage.error((e as Error).message || '保存失败')
  } finally {
    loading.value = false
  }
}
</script>
