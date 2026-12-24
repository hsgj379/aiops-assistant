import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AiChatView from './AiChatView.vue'
import * as aiApi from '@/api/ai'
import * as knowledgeApi from '@/api/knowledge'

vi.mock('@/api/ai', () => ({
  chat: vi.fn(),
  diagnose: vi.fn(),
  listDiagnoses: vi.fn()
}))
vi.mock('@/api/knowledge', () => ({
  listKnowledgeBases: vi.fn()
}))

const mockedChat = vi.mocked(aiApi.chat)
const mockedListKb = vi.mocked(knowledgeApi.listKnowledgeBases)

async function mountView() {
  mockedListKb.mockResolvedValue({ total: 0, page: 1, size: 100, items: [] })
  const wrapper = mount(AiChatView)
  await flushPromises()
  return wrapper
}

function findSendButton(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').find((b) => b.text().includes('发送'))
}

describe('AiChatView 发送链路', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  /**
   * 回归：模板 @click="send" 会把 MouseEvent 当参数传给 send()，
   * 旧实现直接对参数调用 .trim() 抛 TypeError，表现为「点发送没反应、也没有任何请求」。
   * 断言：点击后必须真的发起一次 chat 请求，且问题文本来自输入框。
   */
  it('点击发送按钮会用输入框内容发起真实 chat 请求', async () => {
    mockedChat.mockResolvedValue({
      answer: '先看 HikariCP 的 active/idle 指标，再查慢 SQL。',
      model: 'test-model',
      elapsedMs: 120,
      ragUsed: true,
      ragDegraded: false,
      ragMessage: '已使用实际检索到的知识片段',
      sources: []
    })

    const wrapper = await mountView()
    await wrapper.find('textarea').setValue('连接池耗尽先查什么？')
    await findSendButton(wrapper)!.trigger('click')
    await flushPromises()

    expect(mockedChat).toHaveBeenCalledTimes(1)
    // 默认不开启 RAG（组件 useRag 初始为 false），但请求必须真的带出输入框里的问题
    expect(mockedChat.mock.calls[0][0]).toMatchObject({
      question: '连接池耗尽先查什么？',
      useRag: false
    })
    expect(wrapper.text()).toContain('先看 HikariCP 的 active/idle 指标')
  })

  it('请求失败时保留问题并给出重试入口，重试复用同一条问题', async () => {
    mockedChat.mockRejectedValueOnce(new Error('模型超时'))
    const wrapper = await mountView()
    await wrapper.find('textarea').setValue('如何扩容连接池？')
    await findSendButton(wrapper)!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('模型超时')

    mockedChat.mockResolvedValueOnce({
      answer: '按现有 QPS 上调 maxActive。',
      model: 'test-model',
      elapsedMs: 90,
      ragUsed: false,
      ragDegraded: false,
      ragMessage: null,
      sources: []
    })
    const retry = wrapper.findAll('button').find((b) => b.text().includes('重试'))
    expect(retry).toBeTruthy()
    await retry!.trigger('click')
    await flushPromises()

    expect(mockedChat).toHaveBeenCalledTimes(2)
    expect(mockedChat.mock.calls[1][0]).toMatchObject({ question: '如何扩容连接池？' })
    expect(wrapper.text()).toContain('按现有 QPS 上调 maxActive')
  })
})