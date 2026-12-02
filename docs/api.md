# 接口说明

本文档列出后端接口清单与请求 / 响应示例。实现机制见 [rag-design.md](rag-design.md)，架构图见 [architecture.md](architecture.md)。

## 通用约定

- 所有业务接口返回统一结构 `Result<T>`：

```json
{
  "code": 200,
  "message": "OK",
  "data": {},
  "timestamp": 1764547200000
}
```

- `code` 为业务码，成功为 `200`；异常由全局异常处理映射为 `400/401/403/404/409/500` 等，`message` 为可读错误信息。
- 除注册、登录、健康检查外，所有接口需在请求头携带 `Authorization: Bearer <JWT>`。
- 用户身份**只**从 JWT 解析，不接受客户端传入 `userId`；越权 / 不存在统一返回 `404`（`知识库不存在或无权限访问`），不泄露资源是否存在。
- 时间字段格式为 `yyyy-MM-dd HH:mm:ss`（GMT+8）。

## 接口清单

| 方法与路径 | 认证 | 说明 |
|---|---|---|
| `POST /api/auth/register` | 否 | 用户注册 |
| `POST /api/auth/login` | 否 | 登录，返回 JWT 与用户标识 |
| `GET /api/auth/me` | 是 | 当前登录用户信息（刷新恢复登录态） |
| `GET /api/health` | 否 | 应用存活检查 |
| `GET /api/dashboard/stats` | 是 | 工作台统计（按登录用户隔离） |
| `POST /api/kb` | 是 | 创建私有知识库并自动触发索引 |
| `GET /api/kb` | 是 | 本人知识库分页列表 |
| `GET /api/kb/{id}` | 是 | 知识库详情 |
| `PUT /api/kb/{id}` | 是 | 修改标题、描述、分类、来源与正文 |
| `DELETE /api/kb/{id}` | 是 | 删除知识库并创建向量清理任务 |
| `GET /api/kb/{id}/content` | 是 | 查询 Markdown 正文 |
| `PUT /api/kb/{id}/content` | 是 | 更新正文（允许空字符串清空） |
| `GET /api/kb/{id}/chunks` | 是 | 查询当前 active revision 的知识块 |
| `POST /api/kb/{id}/index` | 是 | 幂等重建或重试失败索引 |
| `GET /api/kb/{id}/index-status` | 是 | 查询索引任务状态 |
| `POST /api/kb/search` | 是 | RAG 检索 |
| `POST /api/ai/chat` | 是 | AI 问答（可选 RAG） |
| `POST /api/ai/diagnose` | 是 | 结构化故障诊断（可选 RAG） |

## 示例

### 登录

`POST /api/auth/login`

```json
{ "username": "demo", "password": "******" }
```

```json
{
  "code": 200,
  "message": "OK",
  "data": { "token": "<JWT>", "username": "demo", "userId": 1 },
  "timestamp": 1764547200000
}
```

### 当前用户

`GET /api/auth/me`

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "id": 1,
    "username": "demo",
    "email": "demo@example.com",
    "phone": null,
    "role": "USER",
    "status": 1,
    "avatar": null,
    "lastLoginAt": "2026-11-30 10:00:00"
  },
  "timestamp": 1764547200000
}
```

### 工作台统计

`GET /api/dashboard/stats`

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "knowledgeCount": 3,
    "indexStatusCounts": { "PENDING": 0, "INDEXING": 1, "INDEXED": 2, "FAILED": 0, "DELETING": 0 },
    "recentKnowledge": [
      { "id": 12, "title": "MySQL 排障手册", "indexStatus": "INDEXED", "activeRevision": 34, "updatedAt": "2026-11-30 09:30:00" }
    ]
  },
  "timestamp": 1764547200000
}
```

### 知识库列表

`GET /api/kb?page=1&size=10`

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "total": 1,
    "page": 1,
    "size": 10,
    "items": [
      {
        "id": 12,
        "title": "MySQL 排障手册",
        "description": "常见连接池与慢查询排查",
        "category": "database",
        "contentType": "markdown",
        "source": "manual",
        "sourceUrl": null,
        "creatorId": 1,
        "isPublic": 0,
        "viewCount": 0,
        "createdAt": "2026-11-30 09:00:00",
        "updatedAt": "2026-11-30 09:30:00"
      }
    ]
  },
  "timestamp": 1764547200000
}
```

### 更新正文

`PUT /api/kb/12/content`

```json
{ "content": "# MySQL 排障\n\n## 连接池耗尽\n..." }
```

保存成功返回 `200`，并异步触发索引；可用 `index-status` 轮询进度。

### 索引状态

`GET /api/kb/12/index-status`

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "taskId": 34,
    "knowledgeId": 12,
    "status": "RUNNING",
    "stage": "EMBEDDING",
    "indexStatus": "INDEXING",
    "activeRevision": 33,
    "attempts": 1,
    "maxAttempts": 3,
    "errorMessage": null,
    "indexedAt": null
  },
  "timestamp": 1764547200000
}
```

### RAG 检索

`POST /api/kb/search`

```json
{ "query": "MySQL 连接池耗尽如何排查", "knowledgeIds": [12], "topK": 5 }
```

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "total": 1,
    "sources": [
      {
        "knowledgeId": 12,
        "title": "MySQL 排障手册",
        "chunkId": 501,
        "chunkIndex": 3,
        "heading": "连接池耗尽",
        "snippet": "检查 max_connections 与等待队列……",
        "score": 0.82
      }
    ]
  },
  "timestamp": 1764547200000
}
```

> `knowledgeIds` DTO 层最多 10 个，但服务层受 `RAG_MAX_KNOWLEDGE_BASES`（默认 5）约束；未指定时只检索本人最近活动知识库。

### AI 问答

`POST /api/ai/chat`

```json
{ "question": "Redis 内存打满怎么处理？", "useRag": true, "knowledgeIds": [12] }
```

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "answer": "先确认 maxmemory 与淘汰策略……",
    "model": "qwen4-max",
    "elapsedMs": 2310,
    "ragUsed": true,
    "ragDegraded": false,
    "ragMessage": "已使用实际检索到的知识片段",
    "sources": [
      { "knowledgeId": 12, "title": "MySQL 排障手册", "chunkId": 501, "chunkIndex": 3, "heading": "连接池耗尽", "snippet": "……", "score": 0.82 }
    ]
  },
  "timestamp": 1764547200000
}
```

### 故障诊断

`POST /api/ai/diagnose`

```json
{
  "serviceName": "order-service",
  "alertTitle": "接口 5xx 激增",
  "alertLevel": "CRITICAL",
  "alertDescription": "近 5 分钟订单接口错误率 18%",
  "logs": "java.sql.SQLTransientConnectionException: HikariPool-1 - Connection is not available",
  "metrics": "hikari_active=50, hikari_pending=120",
  "environment": "prod",
  "useRag": true,
  "knowledgeIds": [12]
}
```

```json
{
  "code": 200,
  "message": "OK",
  "data": {
    "summary": "连接池耗尽导致请求排队与 5xx",
    "severity": "CRITICAL",
    "possibleCauses": ["连接池上限过低", "慢查询占用连接"],
    "troubleshootingSteps": ["查看 hikari_pending 与慢查询日志", "检查 max_connections"],
    "recommendations": ["临时提高池上限并排查慢 SQL（注意重启风险）"],
    "confidence": 0.72,
    "evidence": ["hikari_pending=120", "SQLTransientConnectionException"],
    "confidenceNote": "该置信度由模型给出，属于主观估计，并非经过统计校准的概率。",
    "model": "qwen4-max",
    "elapsedMs": 3120,
    "ragUsed": true,
    "ragDegraded": false,
    "ragMessage": "已使用实际检索到的知识片段",
    "sources": []
  },
  "timestamp": 1764547200000
}
```

## 错误码

| HTTP / code | 含义 |
|---|---|
| 400 | 参数校验失败（如 `topK` 越界、查询为空） |
| 401 | 未认证或登录状态失效 |
| 403 | 已认证但无权访问 |
| 404 | 资源不存在或无权访问（知识库越权统一 404） |
| 409 | 冲突（如用户名已存在） |
| 502 / 503 / 504 | AI 服务异常 / 未配置或限流 / 调用超时 |
| 500 | 服务器内部错误 |
