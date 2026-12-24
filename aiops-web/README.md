# aiops-web

AIOps 助手前端（Vue 3 + TypeScript + Vite + Element Plus + Pinia），通过 Vite 代理对接 `aiops-server`（默认 `127.0.0.1:8080`，前缀 `/api`）。

## 脚本

| 命令 | 说明 |
| --- | --- |
| `npm run dev` | 本地开发（端口 5173，代理 `/api` → `localhost:8080`） |
| `npm run build` | `vue-tsc --noEmit` 类型检查 + `vite build` 产物构建 |
| `npm run preview` | 预览构建产物 |
| `npm test` / `npm run test:run` | Vitest 单次执行（可重复） |
| `npm run test:watch` | Vitest 监听模式 |

## 自动化测试

测试基础设施：Vitest + @vue/test-utils + jsdom（仅测试环境，不引入新的运行时中间件/框架）。

| 测试文件 | 覆盖范围 |
| --- | --- |
| `src/api/request.test.ts` | 请求层：成功解包、业务/HTTP 失败保留错误码与状态、401 清登录态并跳转、Token 头附加 |
| `src/stores/auth.test.ts` | 登录/注册/恢复/登出状态流转，失败时 Token 与用户信息清空 |
| `src/components/common/IndexStatusTag.test.ts` | 索引状态标签的文案与配色（含空值/未知兜底） |
| `src/components/common/MarkdownPreview.test.ts` | 模型输出经 Markdown 渲染，`<script>`/`onerror` 不注入 DOM，常规 Markdown 正常 |
| `src/components/knowledge/KnowledgeFormDialog.test.ts` | 空表单拦截、新建提交载荷、编辑回填与更新提交 |
| `src/views/knowledge/KnowledgeListView.test.ts` | 列表加载 → 空态 → 失败错误条 → 重试后渲染 |
| `src/views/ai/DiagnoseView.test.ts` | 诊断结果结构化渲染（摘要/级别/原因/证据/步骤/建议/引用来源）、失败重试、空数组降级 |

## 安全说明

### Token 存储（现状保留，未改 Cookie 方案）

- 登录后 Token 存于 `localStorage`（见 `src/utils/auth.ts`），Pinia store 与本地缓存两处同步；401 时统一清空并硬跳转登录页。
- **风险**：`localStorage` 可被同源脚本读取，一旦存在 XSS 即可窃取 Token；本项目按既有设计保留该方式，未擅自切换为 HttpOnly Cookie。
- **缓解措施**：所有模型/知识库文本统一走 `MarkdownPreview` 渲染（markdown-it `html: false`，不解析内联 HTML），禁止把模型输出直接以 `v-html` 注入；前端不拼接可执行脚本。
- **后续收紧方向**：后端改为下发 `HttpOnly; Secure; SameSite=Strict` Cookie，前端不再持久化 Token，请求依赖浏览器自动携带。

### 前后端契约

前端类型以 `aiops-server` 的 `dto/` 与 `controller/` 为准；字段名/类型不一致时只改前端适配，不改后端。HTTP 错误与业务错误均封装为 `ApiError`，保留后端 `code` 与 HTTP `status`，不吞错误码。
