# 交付文档索引（docs/project-delivery）

> 面向评审 / 交接：先看本页，再按顺序读。后端 / 前端 / MCP 结论以 **2026-12-28 本机真实运行结果** 为准；端到端与容器编排沿用 **2026-12-24** 历史记录（本轮未重跑），不含推测。

## 阅读顺序

| # | 文档 | 一句话 | 适合谁 |
|---|---|---|---|
| 1 | `baseline.md` | 项目现状基线：技术栈、目录、接口清单、数据模型、既有问题台账 | 接手代码的人 |
| 2 | `architecture.md` | 分层架构、模块职责、关键设计取舍（含为什么不引入 Redis/MQ） | 架构评审 |
| 3 | `business-flow.md` | 三条主流程：知识入库 → 检索 → 问答；告警 → 事件 → 诊断 → 处置；可靠性补偿 | 产品 / 业务方 |
| 4 | `rag-design.md` | 切分、Embedding、Qdrant 索引、检索打分、权限口径、降级策略 | 想改 RAG 的人 |
| 5 | `deployment.md` | 本地 / Docker / 生产三种部署方式，配置项与环境变量说明 | 运维 / 部署 |
| 6 | `testing.md` | 测试分层策略 + 本轮实测数字（211 / 27 / 32；e2e 32 条断言为 2026-12-24 历史记录）+ 复现命令 | 质量 / 评审 |
| 7 | `demo-script.md` | 一键跑通全链路的脚本用法 + 13 步页面演示路线（配截图） | 演示 / 验收 |
| 8 | `known-limitations.md` | 已知限制：功能边界、残余风险、验证盲区，逐条给证据与处置 | 评审 / 风险判断 |
| 9 | `final-acceptance.md` | 最终验收矩阵：交付物、缺陷修复对照、闭环证据、变更清单、回退方式 | 验收决策 |

## 证据目录

- `evidence/`：本轮真实运行日志（2026-12-28）
  - `backend-mvn-verify-2026-12-28.log` — 后端 211 个测试（单元 183 + 集成 28）+ JaCoCo 门禁
  - `frontend-vitest-2026-12-28.log` — 前端 27 个 Vitest（8 文件）
  - `frontend-build-2026-12-28.log` — 前端 `vue-tsc --noEmit && vite build` 类型检查与构建通过
  - `mcp-pytest-2026-12-28.log` — MCP 32 个 pytest
  - `e2e-20261224-104658.log` — 端到端 32 条断言（PASS 32 / FAIL 0），2026-12-24 历史记录，本轮未重跑
  - `e2e-2026*.log` — 2026-12-24 更早的几次运行（含修复前失败现场，保留用于对照）
- `screenshots/`：13 张真实页面截图（`01-login` → `13-diagnosis-history`），取自全栈容器环境 `http://127.0.0.1:8081`

## 当前状态一句话

后端 211 测试全绿（单元 183 + 集成 28）、前端 27 全绿（类型检查与构建通过）、MCP 32 全绿；端到端 32 条断言与容器编排 4 服务 healthy 为 2026-12-24 历史记录，本轮未重跑。代码 HEAD `a67e92a26e67e17cb8804b469ff735d92ef46bcc` 已提交并推送到功能分支 `feature/aiops-reliability-upgrade`（未 merge main）；对应 GitHub Actions 四 job 全部 success：https://github.com/hsgj379/aiops-assistant/actions/runs/52218089714 。