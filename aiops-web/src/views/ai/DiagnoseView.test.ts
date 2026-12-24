import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import DiagnoseView from './DiagnoseView.vue'
import * as aiApi from '@/api/ai'
import * as knowledgeApi from '@/api/knowledge'
import { ApiError } from '@/api/request'

vi.mock('@/api/ai', () => ({
  diagnose: vi.fn(),
  chat: vi.fn(),
  listDiagnoses: vi.fn()
}))
vi.mock('@/api/knowledge', () => ({
  listKnowledgeBases: vi.fn()
}))

const mockedDiagnose = vi.mocked(aiApi.diagnose)
const mockedListKb = vi.mocked(knowledgeApi.listKnowledgeBases)

const resultFixture = {
  summary: '数据库连接池耗尽',
  severity: 'HIGH',
  possibleCauses: ['慢查询堆积', '连接未释放'],
  troubleshootingSteps: ['排查慢 SQL', '扩容连接池'],
  recommendations: ['接入限流保护'],
  confidence: 0.82,
  evidence: ['CPU 告警', '接口延迟上升'],
  confidenceNote: '模型主观估计，非校准概率',
  promptTokens: 100,
  completionTokens: 50,
  model: 'test-model',
  elapsedMs: 320,
  ragUsed: true,
  ragDegraded: false,
  ragMessage: null,
  sources: [
    { knowledgeId: 1, title: 'Runbook DB', chunkId: 10, chunkIndex: 2, heading: '连接池', snippet: '连接池耗尽处理步骤', score: 0.91 }
  ]
}

async function mountView() {
  mockedListKb.mockResolvedValue({ total: 0, page: 1, size: 100, items: [] })
  const wrapper = mount(DiagnoseView)
  await flushPromises()
  return wrapper
}

async function submitDiagnosis(wrapper: ReturnType<typeof mount>) {
  await wrapper.find('input[placeholder="如 order-service"]').setValue('order-service')
  await wrapper.find('input[placeholder="简要描述告警"]').setValue('数据库连接超时')
  const btn = wrapper.findAll('button').find((b) => b.text().includes('开始诊断'))
  if (!btn) throw new Error('未找到诊断按钮')
  await btn.trigger('click')
  await flushPromises()
}

describe('DiagnoseView 诊断结果渲染', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('结构化诊断结果：摘要/级别/原因/证据/步骤/建议/引用来源全部真实渲染', async () => {
    mockedDiagnose.mockResolvedValue(resultFixture)
    const wrapper = await mountView()

    await submitDiagnosis(wrapper)

    expect(wrapper.find('h2').text()).toBe('数据库连接池耗尽')
    const severityTag = wrapper.find('.el-tag--warning')
    expect(severityTag.exists()).toBe(true)
    expect(severityTag.text()).toBe('HIGH')

    // 可能原因
    const causes = wrapper.findAll('.diag-list')[0].findAll('li')
    expect(causes.map((li) => li.text())).toEqual(['慢查询堆积', '连接未释放'])
    // 证据
    const evidence = wrapper.findAll('.diag-list')[1].findAll('li')
    expect(evidence.map((li) => li.text())).toEqual(['CPU 告警', '接口延迟上升'])
    // 排查步骤（时间线）
    expect(wrapper.findAll('.el-timeline-item')).toHaveLength(2)
    // 处理建议
    const recommendations = wrapper.findAll('.diag-list')[2].findAll('li')
    expect(recommendations.map((li) => li.text())).toEqual(['接入限流保护'])
    // 引用来源
    expect(wrapper.text()).toContain('Runbook DB')
    expect(wrapper.text()).toContain('score 0.9100')
    // 置信度 82%
    expect(wrapper.find('.el-progress').attributes('aria-valuenow')).toBe('82')
    // 模型与耗时
    expect(wrapper.text()).toContain('test-model')
    expect(wrapper.text()).toContain('320ms')
  })

  it('诊断失败：展示错误结果与重试入口，不渲染结论区块', async () => {
    mockedDiagnose.mockRejectedValue(new ApiError('AI 服务不可用', 503, 503))
    const wrapper = await mountView()

    await submitDiagnosis(wrapper)

    const result = wrapper.find('.el-result')
    expect(result.exists()).toBe(true)
    expect(result.text()).toContain('AI 服务不可用')
    const retry = wrapper.findAll('button').find((b) => b.text().includes('重新诊断'))
    expect(retry).toBeTruthy()
    expect(wrapper.find('h2').exists()).toBe(false)
  })

  it('后端返回空数组时：各区块降级展示空态，不渲染空列表节点', async () => {
    mockedDiagnose.mockResolvedValue({
      ...resultFixture,
      possibleCauses: [],
      evidence: [],
      troubleshootingSteps: [],
      recommendations: [],
      sources: []
    })
    const wrapper = await mountView()

    await submitDiagnosis(wrapper)

    expect(wrapper.findAll('.el-empty').length).toBeGreaterThanOrEqual(4)
    expect(wrapper.findAll('.el-timeline-item')).toHaveLength(0)
  })
})
