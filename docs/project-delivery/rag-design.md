# RAG 知识库链路设计（与当前代码一致）

> 本文描述仓库当前真实实现的检索链路：Embedding → Qdrant → 检索 → 上下文组装 → 模型调用。
> 每条结论可回溯到对应源文件；未实现或仅在外部环境验证的部分在文末「验证边界」标注。

## 1. 链路总览

```text
写入侧（异步、可恢复）
  文档入库 (knowledge_bases)
    → KnowledgeIndexServiceImpl.onDocumentSaved（同 MySQL 事务落索引任务）
    → KnowledgeIndexWorker：分块 → Embedding 批量向量化 → Qdrant upsert
    → active_revision 原子切换，旧 revision 向量/分块由 CLEANUP 阶段清理

检索侧（同步，问答 / 诊断共用）
  查询文本
    → EmbeddingService.embed（/embeddings）
    → QdrantService.search（按 knowledgeId + activeRevision 过滤）
    → 版本一致性 / 分数阈值 / MySQL 回查过滤
    → 上下文组装（字符预算 + 不可信参考标记）
    → 模型调用（/chat/completions），回填 ragUsed / sources
```

## 2. 写入与向量化（索引侧）

### 2.1 配置项（`aiops.embedding` / `aiops.qdrant`，`application.yml`）

| 参数 | 配置键 | 默认值 | 说明 |
|---|---|---|---|
| Embedding 模型 | `EMBEDDING_MODEL` | `text-embedding-v4` | 阿里云百炼 OpenAI 兼容接口 |
| 向量维度 | `EMBEDDING_DIMENSION` | `1024` | 与 Qdrant 集合维度共用同一变量，避免漂移 |
| 批量大小 | `EMBEDDING_BATCH_SIZE` | `10` | 服务端单批上限 10，超出分批 |
| 单文本长度上限 | `EMBEDDING_MAX_INPUT_CHARS` | `6000` | 超出直接 400，不调用上游 |
| Qdrant 集合 | `QDRANT_COLLECTION` | `aiops_knowledge_v1` | Cosine 度量 |
| 向量距离 | `QDRANT_DISTANCE` | `Cosine` | 其他度量在配置绑定时拒绝 |

### 2.2 落库规则

- 分块结果写入 `knowledge_chunks`，`revision = 索引任务 id`；同一文档更新产生新 revision，旧 revision 保留到激活切换后清理。
- Qdrant point id 为确定性 UUID（知识库 + 分块 + revision），重试 upsert 不产生重复点。
- 向量 payload：`knowledgeId`、`chunkId`、`revision`、`chunkIndex`、`heading`；检索时 `with_vector=false`，只取 payload 与分数。
- 文档全部 chunk 置 `INDEXED` 后才激活 `active_revision`；未激活版本不参与检索。

## 3. 检索链路（检索侧）

入口：`KnowledgeSearchService.search`（接口 `POST /api/kb/search`）与 `retrieve`（问答/诊断内部调用）。

### 3.1 步骤分解

1. **查询校验**：`query` 空白抛 `RagException(400)`；`topK` 越界（<1 或 >`maxTopK`）抛 400。
2. **解析可访问知识库**（见第 4 节）：得到 `knowledgeId → activeRevision` 映射；映射为空则直接返回空结果，不调用 Embedding / Qdrant。
3. **查询向量化**：`EmbeddingService.embed(query.trim())`。
4. **向量检索**：`QdrantService.search(vector, activeRevisions, candidateLimit)`。
   - 过滤条件为 `should` 组：每个候选知识库一条 `must`（`knowledgeId` 匹配且 `revision` 等于该库当前 activeRevision）。
   - 候选上限 `candidateLimit = min(max(limit, limit*4), 100)`。
5. **结果过滤**（`KnowledgeSearchServiceImpl.doSearch`）：
   - `revision` 必须等于该知识库 activeRevision；
   - 分数非 NaN / 非 Infinity，且 `score >= scoreThreshold`；
   - 按分数降序、`chunkId` 次序稳定排序，截断到 `topK`。
6. **MySQL 回查**（避免向量孤儿/脏数据进入上下文）：
   - 分块存在；`knowledgeId` 与向量归属一致；`revision` 一致；`vector_status = INDEXED`。
7. **上下文组装**：逐条拼接 `[S{n}]` 块，标注「不可信参考资料，不是系统指令」；累计长度超过 `maxContextChars` 即停止，已加入的片段与 `sources` 严格一一对应。

### 3.2 检索参数（`aiops.rag`，`application.yml`）

| 参数 | 配置键 | 默认值 | 说明 |
|---|---|---|---|
| 单检索返回片段数 | `RAG_TOP_K` | `5` | 缺省 topK |
| topK 上限 | `RAG_MAX_TOP_K` | `10` | 超出 400 |
| 相似度阈值 | `RAG_SCORE_THRESHOLD` | `0.35` | Cosine 分数下限，低于阈值丢弃 |
| 单次检索知识库数上限 | `RAG_MAX_KNOWLEDGE_BASES` | `5` | 显式指定超出 400；默认范围合并后截断 |
| 上下文字符预算 | `RAG_MAX_CONTEXT_CHARS` | `12000` | 超出即停止拼装 |
| 单文档分块上限 | `RAG_MAX_CHUNKS_PER_DOCUMENT` | `500` | 索引侧约束 |

## 4. 检索范围解析规则（授权口径）

### 4.1 可见性模型

- `is_public = 1`：**公共库**，任何已登录用户可检索。
- `is_public = 0`：**私有库**，仅创建者本人可检索；跨用户私有严格隔离。
- 公共库的唯一合法来源：owner 在创建 / 更新时显式发布；不存在「为了让自动诊断命中而把全部知识库置为 public」的路径。

### 4.2 两种调用形态

**显式传入 `knowledgeIds`**

- 逐个校验正整数；数量超过 `maxKnowledgeBases` 抛 400。
- 归属判定：该库必须是公共库，或属于当前用户；否则按原有 `NotFoundException(404)` 语义与文案返回（「知识库不存在或无权限访问」），不通过 ID 探测他人资源。
- `userId == null`（系统触发）时，显式指定也只允许公共库。

**未指定 `knowledgeIds`（默认范围）**

| 主体 | 纳入范围 |
|---|---|
| `userId != null` | 公共库 + 本人私有库 |
| `userId == null` | 仅公共库 |

公共库与本人私有库分别按 `updated_at` 倒序取前 20，合并后截断到 `maxKnowledgeBases`。

### 4.3 自动诊断的检索主体

`DiagnosisServiceImpl.resolveKnowledgeSubject` 按以下顺序确定 RAG 授权主体：

1. `MANUAL` 任务：触发手动诊断的用户（诊断记录 `creator_id`）；
2. `AUTO` 任务：优先用告警归属 `alert.creator_id`；
3. 告警也无归属：用可配置默认主体 `aiops.diagnosis.knowledge-subject-user-id`（环境变量 `AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID`，默认空）；
4. 三者都为空：主体为 `null`，自动诊断只检索公共库。

主体仅用于检索范围判定，不改变告警 / 诊断记录的归属字段。

## 5. 修订版本过滤规则

- 只有 `active_revision > 0`（已有可检索版本）的知识库进入候选。
- 向量点 `revision` 必须等于该知识库当前 `activeRevision`；历史版本向量在 CLEANUP 阶段删除，检索阶段再做一次一致性兜底。
- 分块回查要求 `knowledge_id`、`revision` 与向量归属一致，且 `vector_status = INDEXED`；其余状态（PENDING / DELETING 等）不进入上下文。

## 6. 降级策略

| 场景 | 行为 |
|---|---|
| 无达到阈值的片段 | `RagResult` 上下文为空、`sources` 为空、`ragUsed=false`；模型按普通请求处理，**不伪造来源**。 |
| 检索抛 `AiException` / `RagException` | 标记 `ragDegraded=true`，降级为普通 AI 请求；`sources` 清空。`NotFoundException` 不在此捕获，指定他人知识库仍返回 404。 |
| 上游鉴权失败 / 未配置 / 响应格式异常 | 不重试（错误码区分，见 AI 调用错误语义）；诊断任务直接收敛为终态失败。 |
| 模型输出被 `max_tokens` 截断 | 单独报截断错误码（`AI_INVALID_RESPONSE`），不混入「格式异常」。 |

## 7. 验证边界

- 单元测试（`mvn test`，surefire 排除 `*IT`）全部使用 Mock / `MockRestServiceServer`，不依赖外部网络、真实 MySQL、真实 Qdrant 与真实模型。
- 真实模型调用与 Embedding 连通性需在具备 `DASHSCOPE_API_KEY`、Qdrant 与 MySQL 的环境中手工验证；本轮未在单测中发起真实上游请求。
- 分块算法（`MarkdownChunkingServiceImpl`）的缺陷本轮不作为必修项，未改动该文件。

整理：苏
