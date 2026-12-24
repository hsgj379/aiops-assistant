import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createRouter, createWebHistory } from 'vue-router'
import KnowledgeListView from './KnowledgeListView.vue'
import * as knowledgeApi from '@/api/knowledge'
import { ApiError } from '@/api/request'

function makeRouter() {
  return createRouter({
    history: createWebHistory(),
    routes: [
      { path: '/', redirect: '/knowledge' },
      { path: '/knowledge', component: { template: '<div />' } }
    ]
  })
}

vi.mock('@/api/knowledge', () => ({
  listKnowledgeBases: vi.fn(),
  getKnowledgeBase: vi.fn(),
  deleteKnowledgeBase: vi.fn()
}))

const mockedList = vi.mocked(knowledgeApi.listKnowledgeBases)

describe('KnowledgeListView 列表交互', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('首屏加载成功且无数据：展示空态，不出现错误条', async () => {
    mockedList.mockResolvedValue({ total: 0, page: 1, size: 10, items: [] })
    const wrapper = mount(KnowledgeListView, { global: { plugins: [makeRouter()] } })
    await flushPromises()

    expect(mockedList).toHaveBeenCalledWith(1, 10)
    expect(wrapper.find('.el-empty').exists()).toBe(true)
    expect(wrapper.find('.error-banner').exists()).toBe(false)
  })

  it('加载失败：错误条展示后端错误消息，点击重试后重新拉取并渲染列表', async () => {
    // 第一次失败
    mockedList.mockRejectedValueOnce(new ApiError('服务器内部错误', 500, 500))
    const wrapper = mount(KnowledgeListView, { global: { plugins: [makeRouter()] } })
    await flushPromises()

    const banner = wrapper.find('.error-banner')
    expect(banner.exists()).toBe(true)
    expect(banner.text()).toContain('服务器内部错误')

    // 重试后成功
    mockedList.mockResolvedValueOnce({
      total: 1,
      page: 1,
      size: 10,
      items: [
        {
          id: 1,
          title: 'KB One',
          description: 'desc',
          category: 'runbook',
          contentType: 'markdown',
          source: null,
          sourceUrl: null,
          creatorId: 1,
          isPublic: true,
          viewCount: 0,
          createdAt: undefined,
          updatedAt: undefined
        }
      ]
    })
    await banner.find('button').trigger('click')
    await flushPromises()

    expect(mockedList).toHaveBeenCalledTimes(2)
    expect(wrapper.find('.error-banner').exists()).toBe(false)
    expect(wrapper.find('.el-table__row').text()).toContain('KB One')
  })
})
