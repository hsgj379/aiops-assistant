import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import MarkdownPreview from './MarkdownPreview.vue'

describe('MarkdownPreview 安全渲染', () => {
  it('关闭 HTML 解析：内联 <script> 不注入 DOM，仅转义为文本', () => {
    const wrapper = mount(MarkdownPreview, {
      props: { content: '<script>alert(1)</script>' }
    })
    const html = wrapper.html()
    expect(html).not.toMatch(/<script[\s>]/i)
    expect(html).toContain('&lt;script&gt;')
  })

  it('内联事件标签（img onerror）被转义，不生成可执行节点', () => {
    const wrapper = mount(MarkdownPreview, {
      props: { content: '<img src=x onerror=alert(1)>' }
    })
    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.html()).toContain('&lt;img')
  })

  it('Markdown 常规语法正常渲染（加粗、列表）', () => {
    const wrapper = mount(MarkdownPreview, {
      props: { content: '**重点**\n- 条目一\n- 条目二' }
    })
    expect(wrapper.find('strong').text()).toBe('重点')
    expect(wrapper.findAll('li')).toHaveLength(2)
  })

  it('空内容显示占位文本', () => {
    const wrapper = mount(MarkdownPreview, { props: { content: '' } })
    expect(wrapper.text()).toBe('（暂无内容）')
  })
})
