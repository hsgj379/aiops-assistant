# 告警 → Incident → 诊断 业务流程（与当前代码一致）

> 本文描述当前仓库真实实现的调用链与状态机。事件只承担「立即唤醒」，MySQL 中的状态才是事实来源；
> 事件丢失由对账调度器按 DB 现状幂等补偿。

## 1. 总体链路

```text
Alertmanager
  │  POST /api/webhook/alertmanager（HMAC-SHA256 验签 + 1MB 上限 + fingerprint 幂等）
  ▼
AlertServiceImpl.ingestWebhook
  │  逐条独立事务（REQUIRES_NEW）：单条坏数据只回滚自己，不毒化整批
  ├─ FIRING：upsert 告警（FIRING/ACKED 保持）→ 落 AUTO 诊断 PENDING 任务
  │          → 发布 AlertFiringEvent（事务提交后 AFTER_COMMIT 唤醒）
  └─ RESOLVED：更新告警（RESOLVED）→ 发布 AlertResolvedEvent
  ▼
IncidentEventListener（AFTER_COMMIT，incidentExecutor 线程池）
  ├─ onAlertFiring：聚合 / 重开 / 新建 Incident
  └─ onAlertResolved：Incident 下无活跃告警时自动 RESOLVED（不覆写人工 resolvedBy）
  ▼
DiagnosisResultRecoveryScheduler（默认 3s 扫描）/ 事件唤醒 / 手动重试
  ▼
DiagnosisServiceImpl.executeDiagnosis
  ├─ claimPending：条件 UPDATE（PENDING→RUNNING，attempts+1，claim_token）原子领取
  ├─ AiService.diagnose（事务外真实模型调用；RAG 主体按规则解析）
  └─ completeSuccess / completeFailureRetry / completeFailureFinal（全部带 claim_token 条件，fencing）
  ▼
补偿调度
  ├─ IncidentReconciliationScheduler（默认 60s）：补聚合、重开残留、关闭无告警 Incident
  └─ DiagnosisResultRecoveryScheduler：超时 RUNNING 退回可重试 / 超次数置 FAILED
```

## 2. 告警（`alerts`）状态机

### 2.1 状态取值

`FIRING` / `ACKED` / `RESOLVED` / `CLOSED`（见 `Alert` 实体注释与 `AlertServiceImpl`）。

### 2.2 迁移规则（`handleAlertItem` / `updateAlert`）

| 当前态 | 入事件 | 迁移后态 | 说明 |
|---|---|---|---|
| 新建 | firing | `FIRING` | 记录 `started_at` / `fired_at`，`recovered_at` 清空 |
| 新建 | resolved | `RESOLVED` | 记录 `recovered_at` |
| `RESOLVED` | firing | `FIRING` | 重新触发，清空 `recovered_at`，刷新 `started_at` |
| `FIRING` | firing | `FIRING` | 周期重发：只刷新 `fired_at`，不重复消耗模型 Token |
| `ACKED` | firing | `ACKED` | 保持人工确认态，刷新 `fired_at` |
| `FIRING` / `ACKED` | resolved | `RESOLVED` | 写 `recovered_at` |

- **severity 升级**：入参严重度高于当前值时覆盖（`CRITICAL > MAJOR > MINOR > WARN > INFO`）；空值归并为 `WARN`。
- **重复 firing 不重复建诊断**：只有「从非活跃态进入 firing」（`transitionedToFiring`）才落 AUTO 诊断任务。

### 2.3 人工操作

| 操作 | 前置条件 | 行为 | 冲突处理 |
|---|---|---|---|
| ACK（`acknowledge`） | 非 `RESOLVED` / `CLOSED` | 条件 UPDATE `WHERE status='FIRING'` → `ACKED`，记录确认人/时间 | 已 `RESOLVED`/`CLOSED` 抛 `ConflictException`；重复 ACK 幂等返回；并发被改抛冲突 |
| Resolve（`resolve`） | 非 `CLOSED` | 条件 UPDATE 活动态 → `RESOLVED`，记录解决人/时间；发布 `AlertResolvedEvent` | 已 `RESOLVED` 幂等返回；`CLOSED` 抛冲突；并发被改抛冲突 |

### 2.4 归属与可见性

- `creator_id IS NULL`：Webhook 接入的系统告警，对所有登录用户可见 / 可诊断。
- `creator_id` 非空：私有告警，仅创建者可访问；越权统一 `NotFoundException(404)`。

## 3. Incident（`incidents`）状态机

### 3.1 状态取值

`OPEN` / `INVESTIGATING` / `RESOLVED` / `CLOSED`（见 `Incident` 实体注释）。

### 3.2 关联与聚合（`onAlertFiring`）

1. **已有关联**：
   - 指向的 Incident 为活动态（`OPEN`/`INVESTIGATING`）→ 跳过聚合；
   - 为 `RESOLVED` → **重新打开**为 `OPEN`：清空上一轮确认 / 解决痕迹，刷新 `last_fired_at`，按告警数与严重度更新；
   - 为 `CLOSED` 等不可重开终态 → 解绑，进入新建 Incident 流程；
   - 绑定指向不存在的记录 → 清理脏关联后重新聚合。
2. **无 service**：无法聚合，直接新建 Incident 并绑定。
3. **匹配活动 Incident**：同 `service` 且 `last_fired_at >= now - 关联窗口`（`webhook.correlation-window-minutes`，默认 5 分钟）；系统告警（creatorId 为空）匹配所有，私有告警只匹配自己的 Incident。取最新一条绑定，刷新告警数 / 最近触发时间 / 严重度。
4. **无匹配**：新建 `OPEN` Incident，绑定告警。

`alert_incidents.alert_id` 唯一约束：一个告警同一时刻最多绑定一个 Incident。

### 3.3 自动关闭（`onAlertResolved`）

- Incident 已非活动态 → 幂等忽略，不覆写人工 `resolved_by` / `resolved_at`。
- 统计绑定告警中 `FIRING`/`ACKED` 数量：为 0 → 置 `RESOLVED`，`resolved_by=NULL`（系统关闭），写 `resolved_at`；否则只刷新告警数与最近触发时间。

### 3.4 人工操作

| 操作 | 行为 |
|---|---|
| ACK（`acknowledge`） | 非终态 → `INVESTIGATING`，记录确认人/时间；`RESOLVED`/`CLOSED` 抛冲突 |
| Resolve（`resolve`） | → `RESOLVED`，记录解决人/时间；已 `RESOLVED` 幂等返回 |

## 4. 诊断任务（`diagnosis_results`）状态机

### 4.1 状态取值

`PENDING` / `RUNNING` / `SUCCESS` / `FAILED`。`RUNNING` 超时由错误码 `TIMEOUT` 标识，次数耗尽为 `MAX_ATTEMPTS`，不是独立状态。

### 4.2 生命周期

| 阶段 | 规则 |
|---|---|
| 创建 | `insertPendingIfAbsent`（`ON DUPLICATE KEY UPDATE id=id`）：无活跃任务时插入 PENDING；已有 PENDING/RUNNING 保持原任务。`uk_diagnosis_alert_active` 唯一约束保证同一告警最多一个活跃任务。 |
| 领取 | `claimPending`：`WHERE status='PENDING' AND attempts < maxAttempts AND (next_retry_at IS NULL OR next_retry_at <= now)`，成功后 `RUNNING`、写 `claim_token`、`attempts+1`、清旧错误。 |
| 成功 | `completeSuccess`：仅当仍为本 Worker 持有的 `RUNNING`（token 匹配）才写回 `SUCCESS`；0 行表示 token 失效 / 被接管，结果丢弃，不覆盖新状态。 |
| 可重试失败 | `completeFailureRetry`：token 匹配且次数未满 → 回到 `PENDING`，写 `next_retry_at`、错误码/文案；0 行再尝试终态失败。 |
| 终态失败 | `completeFailureFinal`：token 匹配且 `RUNNING` → `FAILED`，清空 `next_retry_at`；鉴权失败、未配置、响应格式异常等不可重试错误直接走此路径。 |
| 超时收敛 | `DiagnosisResultRecoveryScheduler`：`RUNNING` 超过 `runTimeoutMs`，未满次数 → 重置 `PENDING`（错误码 `TIMEOUT` + 退避）；已满次数 → `FAILED`。 |
| 到期调度 | 枚举 `PENDING` 且 `next_retry_at` 到期的任务提交执行；次数耗尽的直接收敛 `FAILED`。 |

### 4.3 重试边界（按错误码 / 状态码，不按文案）

| 类别 | 错误码 / 状态 | 是否重试 |
|---|---|---|
| 鉴权失败 | `AI_AUTH_FAILED`（上游 401/403） | 否 |
| 密钥未配置 | `AI_NOT_CONFIGURED` | 否 |
| 上游格式不可解析 / 输出截断 | `AI_INVALID_RESPONSE` | 否 |
| 限流 | `AI_RATE_LIMITED`，状态 429 | 是，等待不得早于 Retry-After |
| 服务端 / 超时 | 5xx、504、网络层 `IOException` | 是 |

退避：指数退避（`base * 2^(attempts-1)`，上限 1 小时）+ equal jitter（`[0, 指数基数]` 内均匀随机）；429 时 `wait = max(随机值, Retry-After)`。诊断 / 问答为无副作用读请求，可重试；鉴权、配置、格式异常不重试。

## 5. 事件与补偿机制

### 5.1 事件边界

- 告警入库与诊断 PENDING 记录在**同一业务事务**内落库；事件仅在事务提交后（`AFTER_COMMIT`）唤醒下游。
- 诊断唤醒走 `diagnosisExecutor`，Incident 聚合走 `incidentExecutor`，两个线程池隔离，避免 AI 慢调用拖慢事件聚合。
- 监听器为独立 Bean，保证调用经过 Spring AOP 代理，`@Transactional` 真正生效。

### 5.2 对账补偿（`IncidentReconciliationScheduler`，默认 60s）

不依赖「事件是否送达」，按 DB 现状反查三类残留并幂等补做：

1. `FIRING`/`ACKED` 但从未绑定 Incident 的告警 → `onAlertFiring` 补聚合；
2. `FIRING`/`ACKED` 却绑定在终态（`RESOLVED`/`CLOSED`）Incident 上的告警 → `onAlertFiring` 重开；
3. 仍活动但已无活跃告警的 Incident → `closeIfNoActiveAlerts` 自动关闭。

单条失败不影响其他条，下一轮对账重试同一条。

### 5.3 诊断恢复（`DiagnosisResultRecoveryScheduler`，默认 3s）

- 超时 `RUNNING`：未满次数重置 `PENDING`（带退避）；满次数置 `FAILED`。
- 到期 `PENDING`：次数未满提交执行；已满次数收敛 `FAILED`。
- 调度器不直接领取任务，领取统一在 `executeDiagnosis` 内原子完成。

## 6. RAG 检索主体（与诊断任务的衔接）

| 任务来源 | 检索主体解析顺序 |
|---|---|
| `MANUAL`（手动诊断） | 触发用户（诊断记录 `creator_id`） |
| `AUTO`（自动诊断） | 告警归属 `creator_id` → 可配置默认主体 `AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID` → 空（仅公共库） |

检索范围与权限规则详见 `rag-design.md` 第 4 节。

## 7. 验证边界

- 上述链路的状态迁移、归属校验、fencing 与补偿分支由单元测试覆盖（`mvn test`，不依赖外部服务）。
- 端到端真实链路（Alertmanager 投递、真实模型 / Embedding / Qdrant / MySQL 联通）需在对应环境手工验证，本轮未在单测中发起真实上游请求。

整理：苏
