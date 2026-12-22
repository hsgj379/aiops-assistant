# Java 学习笔记（结合本次真实改动）

> 用法：每个知识点都对应本次项目里真实改过的一处代码。面试时不要背“定义”，按「问题 → 原理 → 我的改法 → 结果」讲。

---

## 1. Spring AOP 代理与自调用失效（对应 P1-2）

**代码现场**：`IncidentServiceImpl` 原来在同一个类里写：

```java
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
@Async("incidentExecutor")
public void onAlertFiringEvent(AlertFiringEvent event) {
    try { onAlertFiring(event.getAlertId()); } // this.onAlertFiring(...)
    catch (Exception ex) { log.error(...); }
}

@Transactional
public void onAlertFiring(Long alertId) { ...多次写库... }
```

**原理**：
- Spring 的事务、缓存、异步等声明式能力靠 **代理对象** 实现。容器注入的是代理，外部调用先经过代理拦截器，再进入目标方法。
- 类内部 `this.xxx()` 是原始对象自调用，不经过代理，所以 `@Transactional`、`@Async`、`@Cacheable` 统统不生效。
- 而且这里还是先 `@Async` 切到别的线程，`try/catch` 把异常吞掉，问题不会暴露，只会表现为“偶尔数据不一致”。

**改法**：把监听器拆到独立 `@Component IncidentEventListener`，构造注入 `IncidentService`，调用经过代理，`@Transactional` 生效。

**企业场景 / 面试讲法**：
> “我们项目里 Incident 聚合要在告警事务提交后异步执行，监听器和业务方法原本在同一个类，自调用绕过了代理，事务其实没开。我把它拆成独立 Bean 注入接口调用，并补了单元测试验证监听转发。同类问题还有 `@Cacheable` 自调用不命中缓存、`@Async` 自调用变同步。”

**延伸**：需要自调用生效可以用 `AopContext.currentProxy()`（需 `@EnableAspectJAutoProxy(exposeProxy = true)`）或注入自身，但独立 Bean 解耦最清晰。

---

## 2. `@Transactional` 传播行为与共享可变 Bean（对应 P2-5）

**代码现场**：`KnowledgeIndexWorker` 构造器里：

```java
this.transactionTemplate = transactionTemplate;
this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
```

**原理**：
- Spring Boot 自动配置的 `TransactionTemplate` 是单例 Bean，所有注入它的服务共享同一个实例。
- 在 Worker 构造时改它的 `propagationBehavior`，等于把 `DiagnosisServiceImpl`、恢复调度器使用的事务模板也悄悄改成 `REQUIRES_NEW`。
- 传播行为：
  - `REQUIRED`（默认）：有事务就加入，没有就新建；
  - `REQUIRES_NEW`：总是新建事务，挂起外层事务（内外层独立提交/回滚）；
  - `SUPPORTS` / `MANDATORY` / `NOT_SUPPORTED` / `NEVER` / `NESTED` 同理区分。
- 这里 Worker 需要 `REQUIRES_NEW`，是因为它的每个阶段（领取、标记批次、激活、清理）希望独立提交、失败回滚不互相污染，并避免长事务持有连接。

**改法**：复制一个 Worker 专属模板：

```java
TransactionTemplate workerTx = new TransactionTemplate(transactionTemplate.getTransactionManager());
workerTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
```

**面试讲法**：
> “单例 Bean 里存放可变的配置状态是隐患。我们的索引 Worker 需要 REQUIRES_NEW，但不能直接改注入的 TransactionTemplate，因为它和其他服务共享。我改成从 TransactionManager 构造自己的模板，并加了测试断言外部模板传播行为不变。”

---

## 3. JPA 条件更新 / 原子领取 / Fencing Token（项目既有设计，本次理解并沿用）

**代码现场**：`DiagnosisResultRepository`：

```sql
UPDATE diagnosis_results
SET status='RUNNING', claim_token=:token, attempts=attempts+1, ...
WHERE id=:id AND status='PENDING' AND attempts < max_attempts
  AND (next_retry_at IS NULL OR next_retry_at <= :now)
```

**原理**：
- **CAS 思路**：把“读-判断-写”合并成带条件的单条 UPDATE，靠数据库行锁与影响行数判断是否抢到任务，避免分布式锁。
- **Fencing token**：领取时生成唯一 `claim_token`，后续所有写回都带 `WHERE status='RUNNING' AND claim_token=:token`。即使旧 Worker 因 GC 停顿/网络延迟晚回来，它的 token 已失效，UPDATE 影响 0 行，不能覆盖新结果。
- `@Modifying(clearAutomatically = true, flushAutomatically = true)`：执行批量 UPDATE 前先 flush 持久化上下文，执行后清理一级缓存，避免读到旧的实体快照。

**面试讲法**：
> “任务表用条件 UPDATE 做原子领取，不依赖 select for update；写回用 claim_token 做 fencing，解决超时重试后旧结果覆盖新结果的问题。所有状态变更都是幂等条件更新，崩溃后由定时调度把超时 RUNNING 收敛回 PENDING 或 FAILED。”

---

## 4. `@TransactionalEventListener` 与事务同步（对应 P1-2、P2-4 上下文）

- 默认 `@EventListener` 在发布事件时同步执行，此时业务事务还没提交，下游可能查不到未提交数据；如果下游失败还会连带回滚。
- `@TransactionalEventListener(phase = AFTER_COMMIT)` 把监听推迟到事务提交后；配合 `@Async` 切线程池，避免拖慢主链路。
- 代价：事务提交后事件才触发，如果监听失败不会再回滚业务；所以本项目做成“业务事务内落库任务记录，事件只负责唤醒”，即使事件丢失，DB 里的 PENDING 任务也会被 RecoveryScheduler 扫到，这是典型的 **事务表 + 异步唤醒** 模式。
- 注意：`AFTER_COMMIT` 后原事务已提交，监听方法内再写库需要开启新事务（默认 `REQUIRED` 在新线程里就是新事务）。

---

## 5. 全局异常处理与 HTTP 语义（对应 P2-2）

**现象**：Service 抛 `IllegalArgumentException`，Controller 没捕获，最后被 `@RestControllerAdvice` 的 `@ExceptionHandler(Exception.class)` 兜底成 500「服务器内部错误」。

**原则**：
- 404：资源不存在、越权（不暴露资源是否存在）；
- 409 Conflict：资源当前状态与操作冲突（已恢复的告警不能再 ACK）；
- 400：参数校验失败；
- 401 / 403：未认证 / 无权限；
- 500：未预期异常，只记日志不暴露堆栈。

**改法**：业务冲突改抛已有的 `ConflictException`，由专门的 handler 映射 409。**不建议**把 `IllegalArgumentException` 全局映射成 409，因为参数解析、框架内部也会抛它，会把真正的程序 bug 伪装成业务冲突。

---

## 6. CORS 与 `allowCredentials`（对应 P1-4）

- 浏览器同源策略：协议 + 域名 + 端口任一不同即跨域；跨域带 Cookie / Authorization 需要预检和响应头 `Access-Control-Allow-Origin` 等。
- Spring 中 `allowedOriginPattern("*") + allowCredentials(true)` 会把请求来源原样反射到 `Access-Control-Allow-Origin`，等于任何站点都能带用户凭证调接口，风险极高。
- 正确做法：显式白名单（`http://localhost:*`、`https://your-domain`），生产同源部署（Nginx 反代）则无需放开跨域。
- 本次用 `@Value` 注入配置 + 逗号解析 + 空值回退默认，同时加单测覆盖默认/自定义/空白三种情况。

---

## 7. 数据规范化与边界收口（对应 P2-1）

- 同一枚举字段如果在 DB 里同时出现 `critical` 和 `CRITICAL`，所有等值查询、COUNT、索引匹配都会出问题。
- 修复原则：**在系统边界统一规范化一次**，而不是在十处查询里各自 `LOWER()`/`UPPER()`（前者能命中索引，后者对列函数计算通常导致索引失效）。
- 本次在 `AlertServiceImpl.normalizeSeverity` 收口：trim、大写、`WARNING` 别名归并 `WARN`、空值默认 `WARN`；写入、过滤参数、前端类型与展示全部对齐大写。
- 历史数据不属于代码能自动修复的范围，需要单独评估一次性 SQL。

---

## 8. OpenAI 兼容响应解析与防御式取值（对应 P2-4）

- 百炼兼容接口响应结构：
  ```json
  {
    "choices": [{ "message": { "content": "..." }, "finish_reason": "stop" }],
    "usage": { "prompt_tokens": 321, "completion_tokens": 87, "total_tokens": 408 }
  }
  ```
- `finish_reason=length` 表示输出被 `max_tokens` 截断，此时结构化 JSON 往往缺少右括号；如果直接丢给 JSON 解析只会报“格式异常”，掩盖真实原因（输出预算不足）。本项目已经将截断单独识别为不可重试错误。
- Jackson `JsonNode` 取值：`path()` 不会抛 NPE，缺失节点返回 MissingNode；数值字段用 `isNumber() && canConvertToInt()` 判断后再取，避免第三方字段类型变化把主流程打挂。缺陷是 `usage` 缺失时返回 `null` 而不是 0，便于区分“上游没返回”和“真的用了 0 token”。

---

## 9. 测试相关：Mockito 与 MockRestServiceServer（对应本次新增测试）

- **Mockito 严格桩检查**：JUnit 5 `@ExtendWith(MockitoExtension.class)` 默认 strict stubbing，未使用的 `when(...)` 会抛 `UnnecessaryStubbingException`。公共 `@BeforeEach` 里不是每个测试都会用到的桩，用 `lenient().when(...)` 标记，而不要整个类放宽。
- **参数捕获与精确校验**：`ArgumentCaptor` 捕获传入实体断言字段；`verify(repo).completeSuccess(eq(1L), anyString(), ..., eq(520), eq(180), ...)` 校验 token 落库参数位置。
- **MockRestServiceServer**：不启动 Spring 容器，把 `RestTemplate` 绑定到假服务器，能断言请求 JSON（Prompt 是否带不可信声明、是否 `enable_thinking=false`）和模拟各种响应（截断、非法 JSON、429/5xx 等）。
- **测“不变式”而不是只测正常路径**：例如 `constructingWorkerDoesNotMutateSharedTransactionTemplate` 专门验证共享 Bean 没被污染；`SecurityConfigCorsTest` 验证恶意来源被拒绝。

---

## 10. 面试速答清单（配本次项目）

1. **“你项目里怎么保证异步任务不重复执行/不覆盖结果？”**
   → 条件 UPDATE 原子领取 + `claim_token` fencing + 唯一索引 `(alert_id, active_flag)` + 超时恢复调度。
2. **“Spring 事务什么时候失效？”**
   → 自调用绕代理、非 public 方法、异常被吞、抛受检异常未配置 rollbackFor、多线程新线程、传播行为理解错误。本次 Incident 监听器就是自调用典型案例。
3. **“单例 Bean 线程安全吗？”**
   → 无状态单例安全；有可变成员/被修改的共享对象（如本次 TransactionTemplate）不安全。
4. **“为什么用 409 不用 400 表示已恢复告警不能再 ACK？”**
   → 请求语法和参数都合法，是资源当前状态与操作冲突，409 语义更准确，前端也可据此区分。
5. **“CORS 怎么配才安全？”**
   → 显式白名单，避免 `*` + credentials；生产同源反代；需要本地开发时限制 localhost。
6. **“怎么统计大模型调用成本？”**
   → 解析响应 `usage.prompt_tokens/completion_tokens` 持久化，按模型单价汇总；同时记录耗时、重试次数和 RAG 命中率。
