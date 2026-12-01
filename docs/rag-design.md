# RAG 设计说明

本文档描述知识库索引与 RAG 检索的实现机制。架构图见 [architecture.md](architecture.md)，接口清单见 [api.md](api.md)，部署见 [deployment.md](deployment.md)。

## 1. 设计目标

- **可靠索引**：Markdown 保存与索引解耦为异步任务，失败可重试、中断可恢复。
- **检索一致性**：更新过程中旧版本持续可检索，新版本全部就绪后才原子切换。
- **多用户隔离**：知识库归属只来自 JWT 用户，越权统一 404。
- **安全降级**：外部依赖（Embedding / Qdrant）故障时 AI 请求降级为普通问答，不伪造引用。

## 2. 索引调用链路

```text
Markdown 保存（MySQL 事务）
  → 同事务更新 content / contentHash，创建或复用 INDEX 任务（PENDING）
  → 事务提交后 afterCommit 触发 worker.processAsync(taskId)
  → 知识库行锁 claimAndSnapshot：校验 contentHash、task.status=RUNNING、attempts+1、indexStatus=INDEXING
  → qdrantService.ensureCollection()
  → 分块（MarkdownChunkingService），保存带 revision 的 KnowledgeChunk，stage=EMBEDDING
  → 循环：取未 INDEXED 的分块（≤ batchSize）→ 百炼 Embedding → stage=UPSERTING → Qdrant upsert(wait=true) → 标记 INDEXED
  → 全部分块 INDEXED 后 activate：切换 activeRevision、indexStatus=INDEXED、stage=CLEANUP
  → cleanup：删除严格更旧 revision 的 Qdrant Point 与 MySQL 块 → task=SUCCESS/COMPLETED
```

要点：

- **外部调用在事务外**：数据库事务只写 MySQL；Embedding、Qdrant 调用始终位于事务之外。
- **确定性 Point ID**：由 `knowledgeId / revision / chunkIndex` 生成 UUID（`UUID.nameUUIDFromBytes`），重试执行 upsert 不产生重复 Point。
- **分块上限**：超过 `RAG_MAX_CHUNKS_PER_DOCUMENT`（默认 500）直接判失败，防止异常文档导致无界模型调用。
- **空文档**：同样执行 ensureCollection 与激活流程，最终零分块，可正常切换。

## 3. 任务阶段与状态

| 维度 | 取值 |
|---|---|
| 任务操作 | `INDEX`、`DELETE` |
| 任务状态 | `PENDING`、`RUNNING`、`SUCCESS`、`FAILED`、`CANCELLED` |
| 任务阶段 | `CHUNKING`、`EMBEDDING`、`UPSERTING`、`CLEANUP`、`DELETING`、`DISCARDING`、`COMPLETED` |
| 知识库索引状态 | `PENDING`、`INDEXING`、`INDEXED`、`FAILED`、`DELETING` |

## 4. revision 与激活 / 清理

- **revision 使用自增任务 ID**，天然单调递增。
- **激活**：仅当新 revision 的全部分块 `INDEXED` 后才把 `knowledge_bases.active_revision` 切换到该任务 ID，并写入 `indexed_hash`。切换前旧 active revision 继续可检索。
- **清理**：只处理**严格小于当前任务 ID** 的旧 revision（`revision < taskId`），避免旧 CLEANUP 误删较新的 active / staged 数据。
- **取消**：通过 `DISCARDING` 阶段仅清理该任务自身的 revision；若该 revision 恰好是 active，则转为 `CLEANUP` 走正常清理边界。
- **Payload 精简**：Qdrant Payload 只存 `knowledgeId / chunkId / revision / chunkIndex / heading`，正文由 MySQL 块 ID 维护。

## 5. 失败重试与恢复

所有失败均通过 `recordXxxFailure` 分类落库，遵循「未达上限回到 PENDING 重试，达到上限置 FAILED」的统一策略；`KnowledgeIndexRecoveryScheduler` 每 5 秒（`aiops.rag.recovery-scan-ms`，默认 5000）扫描到期任务并重新派发。

| 失败类型 | 代码路径 | 处理方式 |
|---|---|---|
| **Embedding 失败**（分块阶段） | `processIndex` → `embeddingService.embedBatch` 抛异常 → `recordIndexFailure` | 未 `INDEXED` 的分块标记 `FAILED` 并记录错误；`attempts < maxAttempts` → 回到 `PENDING` + `nextRetryAt`；达上限 → `FAILED`，同步知识库 `indexStatus/FAILED` |
| **Qdrant upsert 失败** | `qdrantService.upsertPoints` 抛异常 → `recordIndexFailure` | 同 Embedding 失败：已 `INDEXED` 的批次保留，失败批次回退重试；重试时对同一确定性 Point ID 重新 upsert |
| **cleanup 失败** | `cleanup` → `recordCleanupFailure` | 置 `PENDING` + `CLEANUP` + `nextRetryAt` 持续补偿；若该 revision 仍是 active，保持知识库 `INDEXED` 状态 |
| **DELETE 清理失败** | `processDelete` → `recordDeleteFailure` | 置 `PENDING` + `DELETING` + `nextRetryAt` 持续补偿，不消耗模型额度 |
| **DISCARD 清理失败** | `discardCancelled` → `recordDiscardFailure` | 置 `PENDING`，按是否为 active 回到 `DISCARDING` 或 `CLEANUP` |
| **服务重启 / 中断** | `KnowledgeIndexRecoveryScheduler` | `PENDING` 且 `nextRetryAt` 到期的任务重新派发；`RUNNING` 且 `updatedAt` 超过 `RAG_RECOVERY_STALE_MS`（默认 300s）视为中断，重置为 `PENDING` 后重新派发 |
| **并发写冲突** | `claimAndSnapshot` / `requireRunning` 校验 `contentHash` | 文档在索引期间被再次修改则抛出 `TaskStoppedException`，旧任务被取消，由新任务索引最新内容 |

> 说明：重试间隔由 `RAG_INDEX_RETRY_DELAY_MS`（默认 15000）控制；判定中断的阈值由 `RAG_RECOVERY_STALE_MS`（默认 300000）控制；最大尝试次数由 `RAG_INDEX_MAX_ATTEMPTS`（默认 3）控制。

## 6. 检索设计

```text
用户问题 / 诊断现场
  → JWT 用户身份
  → resolveAccessible：指定 knowledgeIds 逐个校验归属（findByIdAndCreatorId），未指定则取本人最近活动库（≤ RAG_MAX_KNOWLEDGE_BASES）
  → Query Embedding
  → Qdrant 仅搜索本人知识库的 activeRevision（candidateLimit = min(max(topK, topK*4), 100)）
  → 过滤：chunkId 非空、revision == activeRevision、分数有限且 ≥ 阈值、排序取 topK
  → MySQL 批量核对分块（须 INDEXED 且 revision 匹配）
  → 组装不可信上下文（受 RAG_MAX_CONTEXT_CHARS 截断）
  → 进入 Qwen
  → 返回答案 / ragUsed / ragDegraded / 实际 sources
```

约束（依据 `KnowledgeSearchServiceImpl` / `AiServiceImpl`）：

- **归属隔离**：用户身份只来自 JWT；指定他人 / 不存在知识库统一 `NotFoundException`（404）；未指定时绝不默认跨用户。
- **参数上限**：`knowledgeIds` 去重后 ≤ `RAG_MAX_KNOWLEDGE_BASES`（5）；`topK ∈ [1, RAG_MAX_TOP_K]`（默认上限 10）。
- **结果过滤**：仅保留 `revision == activeRevision`、分数有限且 `≥ RAG_SCORE_THRESHOLD`（默认 0.35）的点；回查 MySQL 确认分块为 `INDEXED`。
- **上下文截断**：超出 `RAG_MAX_CONTEXT_CHARS`（默认 12000）即停止追加，避免超长 Prompt。
- **安全降级**：检索阶段 `AiException / RagException` 时置 `ragDegraded=true` 并以普通 AI 继续；`NotFoundException` 不捕获，保持 404。
- **不伪造来源**：`sources` 只包含实际进入上下文的知识来源；空结果或降级时不返回伪造引用。

## 7. 相关配置参数

| 变量 | 默认 | 说明 |
|---|---|---|
| `RAG_TOP_K` / `RAG_MAX_TOP_K` | 5 / 10 | 检索默认数量与上限 |
| `RAG_SCORE_THRESHOLD` | 0.35 | Cosine 相似度阈值 |
| `RAG_MAX_KNOWLEDGE_BASES` | 5 | 单次检索知识库上限 |
| `RAG_MAX_CONTEXT_CHARS` | 12000 | 进入 Prompt 的上下文上限 |
| `RAG_MAX_CHUNKS_PER_DOCUMENT` | 500 | 单文档分块上限 |
| `RAG_INDEX_MAX_ATTEMPTS` | 3 | 模型 / 写入阶段最大尝试次数 |
| `RAG_INDEX_RETRY_DELAY_MS` | 15000 | 重试与补偿间隔（毫秒） |
| `RAG_RECOVERY_STALE_MS` | 300000 | RUNNING 判定中断的时长（毫秒） |
| `CHUNK_TARGET_SIZE` / `CHUNK_MAX_SIZE` / `CHUNK_OVERLAP` | 800 / 1200 / 100 | Markdown 分块参数 |
| `EMBEDDING_DIMENSION` / `EMBEDDING_BATCH_SIZE` | 1024 / 10 | 向量维度与单批条数 |

完整环境变量见 [deployment.md](deployment.md)。
