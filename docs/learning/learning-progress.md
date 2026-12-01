# 学习进度记录

> 每次学习结束后更新本文件。路线见 [00-learning-roadmap.md](00-learning-roadmap.md)（**v2，2026-12-01 15:46 重构**）。
> 最近更新：2026-12-01 15:46

---

## v2 路线重构说明（2026-12-01 15:46）

顺哥明确：**已具备初级全栈基础**，不再从 CRUD / Controller-Service-Repository / Vue / JWT 基础教起。据此：

- `00-learning-roadmap.md` 重写为 v2：删除全部基础重复内容，改为 7 个进阶模块 A~G、27 课线性序列；教学契约升级为「每主题必答 8 问 + 3 道分析型难题」。
- **第 1 课重定义为「AIOps 项目整体架构与核心设计思想」**，第 2 课为「RAG 索引与检索的完整工程实现」。
- **v1 已完成内容全部保留**：下方「已完成」「课程记录」「第一课结束记录」「候选讨论点」四节原样归档，不作废。
- v1 第一课的 3 道随堂测试**学员未作答**，按本次指令直接切换到 v2 新第 1 课；旧题不公布答案，转入「可选复习」，不假装已答。

---

## Git 基线（每次开课前核对，规则 6）

| 核对时间 | 分支 | HEAD | 与远端 | 工作区 | 源码变化 | 结论 |
|---|---|---|---|---|---|---|
| 2026-12-01 14:44 | `main` | `1a044ae` (完整 `1a044ae4333b145166d0d1f9094fd0b80f3fac77`) | `main...origin/main` 同步，无领先/落后 | `M README.md`、`?? docs/images/07-demo-ai-chat-v2.jpg`、`?? docs/learning/` | 源码近 20 分钟 mtime 无变化；82 主类 / 11 测试类 / 30 前端源文件 | **Trae 未新增功能**。README 改动只是截图编号与措辞整理（8 增 / 12 删） |
| 2026-12-01 15:46 | `main` | `1a044ae`（**未变**） | 同上 | `M README.md`、`M docker-compose.yml`、**26 个 `??` 新增 Java 文件**、`?? docs/learning/` | 后端主类 **82 → 108**（+26）；前端仍 30 文件、零变化 | 🔴 **规则 7 触发：Trae 新增告警接入 + 事件聚合 + 自动诊断 + 结果持久化**。全部为工作区未提交文件，HEAD 未动；`docker-compose.yml` 改 Qdrant 为命名卷。v1「告警/诊断历史仅规划」结论作废 |

后续每节课开头重新执行只读核对，与本表对比；若 HEAD 或源码清单变化，优先分析 Trae 新功能（规则 7）。

> 附带更正（v1）：第一课讲义中「后端 76 个主类、前端 26 个源文件」为手工计数错误，精确值为 **82 / 30**（当时值），已在路线文档更正；本轮复核为 **108 / 30**。

---

## 当前状态

| 项 | 内容 |
|---|---|
| 所处路线 | **v2 · 模块 A（系统架构与核心设计思想）** |
| 当前课程 | **L01：AIOps 项目整体架构与核心设计思想** |
| 状态 | 🟡 **已讲授，等待学员回答 3 道分析型难题**（答案未公布） |
| 下一动作 | 学员作答 → 逐题纠正 → 才进入 **L02：RAG 索引与检索的完整工程实现** |
| 协作规则 | 双 AI 分工 10 条规则生效；本导师只读、不碰 Git 写操作、不启动服务、只写 `docs/learning/` |
| 本轮文件变更 | `00-learning-roadmap.md`（v2 重写）、`learning-progress.md`（本文）、`01-project-architecture.md`（L01 讲义，**新建**）。未动任何 Java/Vue/SQL/配置文件 |

---

## 已完成（v1 + v2 累计，永久保留）

- [x] 项目只读扫描（目录 / README / 架构文档 / 后端 / 前端 / 表结构 / RAG 核心代码）
- [x] 功能落地核实：已实现 / 部分实现 / 仅规划 / 未实现四类清单
- [x] 代码与文档差异核实（v1 5 处；v2 扩充至 8 处，含 Trae 新代码注释与实现不符）
- [x] 纠正后的真实 RAG 链路（补 MySQL 前置校验、二次查库、降级分支；v2 补自动诊断分支）
- [x] 建立 `docs/learning/` 与学习路线（v1 六阶段 → v2 七模块 27 课）
- [x] v1 第一课讲授（通俗全流程 + 架构图 + 诊断流程图 + 真实案例）
- [x] **2026-12-01 15:46 二次只读核对**：发现并读透 Trae 新增 26 个主类（告警 / 事件 / 诊断 / 线程池 / 幂等 / 权限隔离）
- [x] 建立问题登记册 ISSUE-01~08（只记录，不代改）
- [x] **L01 讲授**（架构设计思想、模块协作、三条核心数据流、8 问、3 道难题）

---

## 待学习（v2 课表，详见路线第六节）

| 课次 | 主题 | 状态 |
|---|---|---|
| L02 | RAG 索引与检索的完整工程实现 | ⏭ 下一课（L01 作答并纠正后开） |
| L03~L08 | Java 后端进阶：事务传播 / 线程池 / 幂等 / 并发一致性 / 重试补偿 / 权限边界 | ⚪ |
| L09~L11 | Trae 新链路：Webhook 状态机 / 事件解耦与 Incident 聚合 / 自动诊断状态机 | ⚪ |
| L12~L16 | 分块、Embedding、向量空间、Qdrant、检索链路、Prompt/幻觉、Token/成本 | ⚪ |
| L17~L18 | Agent / Function-Tool Calling / MCP（**仅原理，当前未实现**） | ⚪ |
| L19~L23 | 模块化单体、Redis/RabbitMQ 场景、限流熔断、索引/执行计划、双存储一致性、部署排错 | ⚪ |
| L24 | 前后端交互与数据流（Vue 基础已掌握，精简） | ⚪ |
| L25~L27 | 面试实战：架构讲解 / 真实问题与选型 / Java+RAG+系统设计 | ⚪ |

> v1 的「阶段二 Java 后端 12 个基础知识点」「阶段四 Vue 基础」等重复内容按本次指令**已从课表删除**；仅保留项目特殊实现作为补充点。

---

## 薄弱知识点 / 易错点

> 由随堂测试与回答情况逐步填充，暂不预设。

| 记录日期 | 知识点 | 具体问题 | 处理 |
|---|---|---|---|
| — | — | — | — |

---

## 课程记录

| 课次 | 日期 | 主题 | 随堂测试 | 结果 |
|---|---|---|---|---|
| 1（v1） | 2026-12-01 | 这个 AIOps 项目到底是怎么工作的？ | 3 题（基础理解 / 项目分析 / 面试） | ⏳ 未作答，学员主动切换 v2；答案未公布，转「可选复习」 |
| L01（v2） | 2026-12-01 | AIOps 项目整体架构与核心设计思想 | 3 道分析型难题 | ⏳ 等待作答，答案未公布 |

---

## v1 第一课 · 结束记录（6 项，原样归档保留）

**1. 本节学习内容**
- 「运维问诊诊所」类比：JWT=手环、知识库=档案柜、Embedding=语义坐标标签、Qdrant=挑卡片的机器、Qwen=坐诊专家、MySQL=前台登记本
- 系统总体架构图、一次 AI 诊断五步流程图
- 三条核心请求链路：登录 / 创建知识库 / AI 诊断
- 真实案例串联：MySQL 连接池耗尽手册（11 分块、相似度 0.7757、CRITICAL、15.6s）
- 四个设计决策的「为什么」：无状态 JWT、异步索引、向量库回查 MySQL、归属隔离
- 只读扫描结论：已实现 / 仅规划 / 未实现，及 5 处代码与文档差异

**2. 涉及的真实代码文件**
- 认证：`config/SecurityConfig.java`、`config/JwtAuthFilter.java`、`config/JwtUtil.java`、`service/AuthService.java`、`service/UserDetailsServiceImpl.java`、`controller/AuthController.java`
- 前端入口：`aiops-web/src/views/auth/LoginView.vue`、`api/request.ts`、`api/auth.ts`、`stores/auth.ts`、`utils/auth.ts`、`router/index.ts`
- 知识库：`controller/KnowledgeBaseController.java`、`service/impl/KnowledgeBaseServiceImpl.java`、`service/impl/KnowledgeIndexServiceImpl.java`
- 索引：`service/impl/KnowledgeIndexWorker.java`、`service/impl/KnowledgeIndexRecoveryScheduler.java`、`config/KnowledgeIndexAsyncConfig.java`
- 检索与 AI：`controller/KnowledgeRagController.java`、`controller/AiController.java`、`service/impl/KnowledgeSearchServiceImpl.java`、`service/impl/EmbeddingServiceImpl.java`、`service/impl/QdrantServiceImpl.java`、`service/impl/AiServiceImpl.java`
- 基础设施：`docker-compose.yml`、`application.yml`、`sql/schema.sql`

**3. 已掌握的知识**
⏳ 待随堂测试作答后，依据回答逐项确认填写（不预填、不编造）。**该测试未作答，随 v2 切换转入可选复习。**

**4. 还不理解的知识**
⏳ 待作答后填写。当时待验证点：① `activeRevision` 到底在什么时候切换；② 来源引用的成因与去 Qdrant 后的后果；③ Redis / RabbitMQ 如何如实向面试官表述。（**仍未验证，已带入 v2 L01/L02 的考察范围**）

**5. 需要复习的内容**
- `dispatchAfterCommit()` 为什么必须等事务提交才派发异步任务
- MySQL（事实）与 Qdrant（语义）的职责边界
- 「表已建、代码未用」与「已编排、未接入」两类规划残留的区别
- 「Markdown 文档上传」在本项目中并不存在，只有正文 JSON 提交 + 清洗

**6. 下一节课的学习目标**
v1 原计划第二课：系统总体架构与组件职责 —— **已被 v2 重构取代**。v2 的下一课为 L02「RAG 索引与检索的完整工程实现」。

---

## L01（v2 第一课）· 结束记录（6 项）

**1. 本节学习内容**
- 为什么是「模块化单体」而不是微服务：单团队、强事务边界、外部 AI 依赖慢、无多服务拆分收益
- 四条架构设计主线：① 状态与语义分离（MySQL 事实 / Qdrant 语义 / 百炼推理）；② 所有慢调用推到事务外（索引 `afterCommit`、诊断 `AFTER_COMMIT` 事件）；③ 对外入口收窄（JWT 上下文取 userId、webhook permitAll + HMAC）；④ 用 revision 与状态机换一致性
- 模块协作全景与三条核心数据流：知识库索引流 / 手动 RAG 诊断流 / 告警自动诊断流（Trae 新增）
- 组件职责边界与「谁写谁读」矩阵；四个存储/中间件的真实落地状态
- 8 个必答问题逐一回答（含替代方案对比、优缺点、十倍规模、面试深挖）

**2. 涉及的真实代码文件**
- 架构骨架：`AiopsAssistantApplication.java`、`config/SecurityConfig.java`、`config/AsyncConfig.java`、`config/KnowledgeIndexAsyncConfig.java`、`config/WebhookProperties.java`
- 索引流：`KnowledgeBaseServiceImpl`、`KnowledgeIndexServiceImpl.dispatchAfterCommit()`、`KnowledgeIndexWorker`、`KnowledgeIndexRecoveryScheduler`、`MarkdownChunkingServiceImpl`、`EmbeddingServiceImpl`、`QdrantServiceImpl`
- 检索/诊断流：`KnowledgeRagController`、`AiController`、`AiServiceImpl.prepareRag()/diagnose()`、`KnowledgeSearchServiceImpl.retrieve()/doSearch()/resolveAccessible()`
- 告警流（Trae 新增）：`AlertmanagerWebhookController`、`AlertServiceImpl`、`DiagnosisServiceImpl`、`IncidentServiceImpl`、`event/AlertFiringEvent`、`event/AlertResolvedEvent`、`AlertRepository.findByFingerprintForUpdate`
- 基础设施：`docker-compose.yml`、`application.yml`（`ddl-auto: validate`）、`sql/schema.sql`

**3. 已掌握的知识**
⏳ 待 L01 三道难题作答后，依据回答逐项确认填写（不预填、不编造）。

**4. 还不理解的知识**
⏳ 待作答后填写。

**5. 需要复习的内容**
- `TransactionSynchronization.afterCommit()` 与 `@TransactionalEventListener(AFTER_COMMIT)` 两种「事务外触发」的差别（L03 展开）
- `activeRevision` 切换时机、Qdrant 里只存 ID 不存正文的原因（L02 展开）
- 「已编排 / 未接入」「表已建 / 代码已用」四类状态的准确表述
- v1 遗留 3 题 + 本轮 ISSUE-01~08 中标注为「面试易讲错」的 ISSUE-02 / ISSUE-03

**6. 下一节课的学习目标**
**L02：RAG 索引与检索的完整工程实现** —— 从 Markdown 正文提交、分块、Embedding、Qdrant upsert、revision 切换，到检索侧 MySQL 前置校验、两次查库、阈值过滤、context 组装、引用来源，一次打通；并回答「向量库里为什么不存正文」「双存储怎么保证一致」「十倍文档量会崩在哪」。
先决条件：L01 的 3 道难题已完成逐题纠正。

---

## 已发现的候选讨论点（后续课程展开，不擅自改代码）

### v1 归档（6 条，原样保留）
1. `schema.sql` 建了 6 张无 Entity 的规划表，与 `ddl-auto=validate` 并存，属于设计残留。（**v2 更新**：`alerts` 已被启用，剩 5 张；另新增 3 表缺 DDL，见 ISSUE-01）
2. `application.yml` 配置了 redis / rabbitmq 连接池参数但业务零调用，容易被误认为「已用缓存 / 消息队列」。（**v2 复核：仍为 0 处**）
3. `is_public` 字段 DDL 默认 1，代码显式写 0 并只按 `creatorId` 隔离。
4. `KnowledgeIndexAsyncConfig` 线程池 core=max=1，索引任务全局单线程串行，靠 64 段 stripe 锁做知识库级别互斥。
5. `KnowledgeSearchServiceImpl.retrieve()` 对同一批 chunk 查了两次 MySQL（核验 + 取正文）。
6. `AiServiceImpl` 无重试，仅做异常分类映射；README 也注明「真实 429 限流未主动制造」。

### v2 新增（ISSUE-01~08，详见路线第十节）
7. 🔴 三张新表无 DDL + 旧 `alerts` 表缺列 + `ddl-auto: validate` → 启动校验风险。
8. 🟠 `@Async` 自调用失效导致 AI 调用留在长事务内；`runDiagnosis` 悲观锁注释与实现不符。
9. 🟠 自动诊断传 `null` userId，与私有知识库归属隔离冲突，RAG 大概率命中不到。
10. 🟡 Token 字段未填、`aiops.webhook.*` 未配置、诊断无重试/超时/恢复、前端页面与后端脱节。
11. ✅ 正面素材：Qdrant 从 NTFS bind mount 改命名卷，规避 mmap 落盘失败（面试「真实问题」用）。

> 以上全部**只记录问题与建议方向**，是否修改、何时修改由顺哥决定并交给 Trae 执行；本导师不碰业务代码。
