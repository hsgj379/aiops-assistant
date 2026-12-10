# MySQL 连接池耗尽故障排查手册

> 示例文档，用于跑通「新建知识库 → 粘贴正文 → 向量索引 → RAG 检索」链路。内容为通用排查思路，可直接复制到知识库正文框。

## 一、现象

- 应用侧报 `HikariPool-1 - Connection is not available, request timed out after 30000ms`
- 接口大面积超时，但数据库 CPU、内存、磁盘 IO 均未打满
- `SHOW PROCESSLIST` 中 `Sleep` 状态的连接数接近 `max_connections`
- 重启应用后短时间恢复正常，几分钟后再次复现

## 二、先确认三件事

1. 是**连接池满**还是**数据库连接数满**：看应用 `activeConnections` 与 MySQL `Threads_connected` 的差值
2. 是**慢 SQL 占住连接**还是**连接未归还**：看 `SHOW FULL PROCESSLIST` 中长时间 `Query`/`Locked` 的语句
3. 是**流量突增**还是**泄漏**：对比 QPS 曲线与 `activeConnections` 曲线是否同步上涨

## 三、常见原因

- **慢 SQL 占满连接**：缺索引、大表全扫、深分页 `LIMIT 100000, 20`
- **连接泄漏**：手工 `getConnection()` 未在 `finally` 释放，或事务中包裹了 HTTP/文件等外部调用
- **事务过长**：一个事务里做批量循环、调用第三方接口，连接被长时间持有
- **池参数不合理**：`maximumPoolSize` 远大于数据库可承载连接数，或 `connectionTimeout` 设置过短导致误判
- **数据库侧限制**：`max_connections` 被其他实例占满，或 `wait_timeout` 过短导致连接被服务端回收

## 四、处置步骤

1. **止血**：先摘流量或重启异常实例，避免雪崩；不要直接 `KILL` 数据库连接，可能留下未提交事务
2. **定位**：按 `SELECT * FROM information_schema.processlist WHERE command<>'Sleep' ORDER BY time DESC` 找出最久的语句
3. **验证**：对怀疑的 SQL 执行 `EXPLAIN`，确认是否走索引、扫描行数是否异常
4. **修复**：补索引或改写 SQL；外部调用移出事务；统一用 `try-with-resources` 关闭连接
5. **加固**：配置 `leakDetectionThreshold`（如 10s）主动暴露泄漏；对连接池使用率、`Threads_connected` 加监控告警

## 五、预防措施

- 连接池使用率超 70% 持续 1 分钟即告警，不等超时
- 所有跨服务调用、文件读写、消息发送一律移出数据库事务
- 慢 SQL 日志阈值设为 1s，纳入每日巡检
- 核心接口做压测，确认 `maximumPoolSize` 与数据库承载能力的匹配关系
