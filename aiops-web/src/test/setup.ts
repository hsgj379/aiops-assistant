import { config } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'

// 全局挂载 Element Plus 与图标，页面组件无需重复注册
config.global.plugins = [ElementPlus]
for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  config.global.components[key] = component
}

// jsdom 不提供 ResizeObserver，Element Plus 部分组件（表格/下拉）会探测，给一个空实现兜底
class ResizeObserverStub {
  observe(): void {}
  unobserve(): void {}
  disconnect(): void {}
}
;(globalThis as unknown as { ResizeObserver: typeof ResizeObserverStub }).ResizeObserver = ResizeObserverStub

// 滚动 API 在 jsdom 中为空实现即可
Element.prototype.scrollTo = () => {}
