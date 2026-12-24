import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import IndexStatusTag from './IndexStatusTag.vue'

describe('IndexStatusTag', () => {
  it('INDEXED 渲染「已索引」成功色标签', () => {
    const wrapper = mount(IndexStatusTag, { props: { status: 'INDEXED' } })
    const tag = wrapper.find('.el-tag')
    expect(tag.text()).toBe('已索引')
    expect(tag.classes()).toContain('el-tag--success')
  })

  it('FAILED 渲染「索引失败」危险色标签', () => {
    const wrapper = mount(IndexStatusTag, { props: { status: 'FAILED' } })
    const tag = wrapper.find('.el-tag')
    expect(tag.text()).toBe('索引失败')
    expect(tag.classes()).toContain('el-tag--danger')
  })

  it('PENDING 渲染「待索引」信息色标签', () => {
    const wrapper = mount(IndexStatusTag, { props: { status: 'PENDING' } })
    const tag = wrapper.find('.el-tag')
    expect(tag.text()).toBe('待索引')
    expect(tag.classes()).toContain('el-tag--info')
  })

  it('空值/未知状态兜底为「未知」信息色标签，不抛错', () => {
    const wrapper = mount(IndexStatusTag, { props: { status: null } })
    const tag = wrapper.find('.el-tag')
    expect(tag.text()).toBe('未知')
    expect(tag.classes()).toContain('el-tag--info')

    const unknown = mount(IndexStatusTag, { props: { status: 'NOT_A_STATUS' } })
    expect(unknown.find('.el-tag').text()).toBe('NOT_A_STATUS')
  })
})
