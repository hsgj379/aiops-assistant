import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import KnowledgeFormDialog from './KnowledgeFormDialog.vue'
import * as knowledgeApi from '@/api/knowledge'

vi.mock('@/api/knowledge', () => ({
  createKnowledgeBase: vi.fn(),
  updateKnowledgeBase: vi.fn()
}))

const mockedCreate = vi.mocked(knowledgeApi.createKnowledgeBase)
const mockedUpdate = vi.mocked(knowledgeApi.updateKnowledgeBase)

async function mountDialog(editing: unknown = null) {
  const wrapper = mount(KnowledgeFormDialog, {
    props: { modelValue: false, editing: editing as never }
  })
  await wrapper.setProps({ modelValue: true })
  await flushPromises()
  return wrapper
}

function submitButton(wrapper: ReturnType<typeof mount>) {
  const btn = wrapper.findAll('button').find((b) => b.text().includes('保存'))
  if (!btn) throw new Error('未找到保存按钮')
  return btn
}

describe('KnowledgeFormDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('标题/正文为空时提交被拦截，不调用创建/更新接口，也不回传保存结果', async () => {
    const wrapper = await mountDialog()

    await submitButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockedCreate).not.toHaveBeenCalled()
    expect(mockedUpdate).not.toHaveBeenCalled()
    expect(wrapper.emitted('saved')).toBeUndefined()
  })

  it('新建模式：填写后提交，按表单字段调用创建接口并回传保存结果', async () => {
    mockedCreate.mockResolvedValue({
      id: 9,
      title: '标题A',
      description: '描述A',
      category: '分类A',
      content: '正文A',
      contentType: 'markdown',
      source: null,
      sourceUrl: null,
      creatorId: 1,
      isPublic: true,
      viewCount: 0,
      createdAt: undefined,
      updatedAt: undefined
    })
    const wrapper = await mountDialog()

    await wrapper.find('input[placeholder="知识库标题"]').setValue('标题A')
    await wrapper.find('textarea[placeholder="可选，简要描述"]').setValue('描述A')
    await wrapper.find('input[placeholder="如 runbook / postmortem / faq"]').setValue('分类A')
    await wrapper.find('textarea[placeholder="支持 Markdown 语法"]').setValue('正文A')

    await submitButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockedCreate).toHaveBeenCalledWith({
      title: '标题A',
      description: '描述A',
      category: '分类A',
      content: '正文A'
    })
    expect(mockedUpdate).not.toHaveBeenCalled()
    expect(wrapper.emitted('saved')).toHaveLength(1)
    expect(wrapper.emitted('saved')?.[0]?.[0]).toMatchObject({ id: 9, title: '标题A' })
  })

  it('编辑模式：回填已有记录，提交调用更新接口并携带主键', async () => {
    mockedUpdate.mockResolvedValue({
      id: 5,
      title: '旧标题',
      description: '旧描述',
      category: '旧分类',
      content: '旧正文',
      contentType: 'markdown',
      source: null,
      sourceUrl: null,
      creatorId: 1,
      isPublic: true,
      viewCount: 3,
      createdAt: undefined,
      updatedAt: undefined
    })
    const wrapper = await mountDialog({
      id: 5,
      title: '旧标题',
      description: '旧描述',
      category: '旧分类',
      content: '旧正文'
    })

    expect((wrapper.find('input[placeholder="知识库标题"]').element as HTMLInputElement).value).toBe('旧标题')
    expect((wrapper.find('textarea[placeholder="支持 Markdown 语法"]').element as HTMLTextAreaElement).value).toBe('旧正文')

    await submitButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockedUpdate).toHaveBeenCalledWith(5, {
      title: '旧标题',
      description: '旧描述',
      category: '旧分类',
      content: '旧正文'
    })
    expect(mockedCreate).not.toHaveBeenCalled()
  })
})
