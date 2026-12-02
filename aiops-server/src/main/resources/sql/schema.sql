-- =====================================================================
-- AI DevOps Assistant
-- AIOps 核心表初始化 DDL（MySQL 8.0+ / InnoDB / utf8mb4）
--
-- 适用场景：全新数据库初始化（当前 13 张表）。
--   已有旧库请勿重跑本脚本，按顺序执行增量迁移：
--     V4__rag_indexing.sql → V5__diagnosis_reliability.sql
--
-- 执行方式（项目根目录，PowerShell 管道）：
--   Get-Content -Raw .\aiops-server\src\main\resources\sql\schema.sql | mysql -u aiops -p aiops_assistant
--
-- Hibernate 配置 ddl-auto=validate —— 启动时只校验 schema，
--   不会自动修改/删除已有表。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `aiops_assistant`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `aiops_assistant`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ---------------------------------------------------------------------
-- 1. 用户表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `users` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`        VARCHAR(64)  NOT NULL                COMMENT '登录用户名',
    `password_hash`   VARCHAR(128) NOT NULL                COMMENT 'BCrypt 哈希',
    `email`           VARCHAR(128) DEFAULT NULL             COMMENT '邮箱',
    `phone`           VARCHAR(32)  DEFAULT NULL             COMMENT '手机号',
    `role`            VARCHAR(32)  NOT NULL DEFAULT 'USER'  COMMENT '角色 ADMIN/USER',
    `status`          TINYINT      NOT NULL DEFAULT 1       COMMENT '1 启用 0 禁用',
    `avatar`          VARCHAR(256) DEFAULT NULL             COMMENT '头像 URL',
    `last_login_at`   DATETIME     DEFAULT NULL             COMMENT '最后登录时间',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    KEY `idx_email` (`email`),
    KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- ---------------------------------------------------------------------
-- 2. 告警表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `alerts` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT,
    `rule_id`          VARCHAR(64)   DEFAULT NULL            COMMENT '触发的规则 ID',
    `fingerprint`      VARCHAR(64)   NOT NULL DEFAULT ''     COMMENT '告警唯一指纹（Alertmanager fingerprint）',
    `name`             VARCHAR(256)  NOT NULL                COMMENT '告警名称',
    `severity`         VARCHAR(16)   NOT NULL DEFAULT 'WARN' COMMENT 'CRITICAL/MAJOR/MINOR/WARN/INFO',
    `status`           VARCHAR(16)   NOT NULL DEFAULT 'FIRING' COMMENT 'FIRING/ACKED/RESOLVED/CLOSED',
    `source`           VARCHAR(64)   DEFAULT NULL            COMMENT '告警来源（Prometheus/自建等）',
    `target`           VARCHAR(256)  DEFAULT NULL            COMMENT '告警目标（host/service）',
    `service`          VARCHAR(128)  DEFAULT NULL            COMMENT '所属服务',
    `creator_id`       BIGINT        DEFAULT NULL            COMMENT '告警归属用户（手动创建）',
    `acknowledged_by`  BIGINT        DEFAULT NULL            COMMENT 'ACK 操作人',
    `acknowledged_at`  DATETIME      DEFAULT NULL            COMMENT 'ACK 时间',
    `resolved_by`      BIGINT        DEFAULT NULL            COMMENT '手动 Resolve 操作人',
    `message`          VARCHAR(1024) DEFAULT NULL            COMMENT '告警消息',
    `trace_id`         VARCHAR(64)   DEFAULT NULL            COMMENT '分布式追踪 ID',
    `labels_json`      JSON          DEFAULT NULL            COMMENT 'Prometheus labels 或自定义扩展',
    `annotations_json` JSON          DEFAULT NULL            COMMENT '告警注解（Alertmanager annotations）',
    `raw_data_json`    JSON          DEFAULT NULL            COMMENT '原始告警事件数据',
    `generator_url`    VARCHAR(512)  DEFAULT NULL            COMMENT 'Alertmanager generatorURL',
    `started_at`       DATETIME      DEFAULT NULL            COMMENT '首次触发时间',
    `fired_at`         DATETIME      DEFAULT NULL            COMMENT '最近一次触发时间',
    `recovered_at`     DATETIME      DEFAULT NULL            COMMENT '恢复时间',
    `created_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_severity_status` (`severity`, `status`),
    KEY `idx_target` (`target`(128)),
    KEY `idx_trace_id` (`trace_id`),
    KEY `idx_started_at` (`started_at`),
    KEY `idx_fingerprint` (`fingerprint`),
    KEY `idx_creator_status` (`creator_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='告警表';

-- ---------------------------------------------------------------------
-- 3. 指标表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `metrics` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT,
    `name`        VARCHAR(128)  NOT NULL                COMMENT '指标名',
    `value`       DOUBLE        NOT NULL                COMMENT '值',
    `unit`        VARCHAR(16)   DEFAULT NULL            COMMENT '单位',
    `tags_json`   JSON          DEFAULT NULL            COMMENT '维度标签（host/service/endpoint/...）',
    `timestamp`   DATETIME      NOT NULL                COMMENT '采样时间',
    `source`      VARCHAR(64)   DEFAULT NULL            COMMENT '采集来源',
    `created_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_name_ts` (`name`, `timestamp`),
    KEY `idx_ts` (`timestamp`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='指标表';

-- ---------------------------------------------------------------------
-- 4. 日志表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `logs` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT,
    `trace_id`         VARCHAR(64)   DEFAULT NULL            COMMENT '分布式追踪 ID',
    `span_id`          VARCHAR(32)   DEFAULT NULL            COMMENT 'Span ID',
    `level`            VARCHAR(16)   NOT NULL                COMMENT 'TRACE/DEBUG/INFO/WARN/ERROR/FATAL',
    `service`          VARCHAR(64)   DEFAULT NULL            COMMENT '服务名',
    `host`             VARCHAR(128)  DEFAULT NULL            COMMENT '主机名/IP',
    `thread_name`      VARCHAR(128)  DEFAULT NULL,
    `logger`           VARCHAR(256)  DEFAULT NULL,
    `message`          TEXT          NOT NULL                COMMENT '日志消息',
    `exception_stack`  MEDIUMTEXT    DEFAULT NULL            COMMENT '异常堆栈',
    `timestamp`        DATETIME      NOT NULL                COMMENT '日志产生时间',
    `created_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_trace_id` (`trace_id`),
    KEY `idx_service_ts` (`service`, `timestamp`),
    KEY `idx_level_ts` (`level`, `timestamp`),
    KEY `idx_ts` (`timestamp`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日志表';

-- ---------------------------------------------------------------------
-- 5. 工单表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `tickets` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT,
    `title`            VARCHAR(256)  NOT NULL,
    `description`      TEXT          DEFAULT NULL,
    `type`             VARCHAR(32)   NOT NULL DEFAULT 'INCIDENT' COMMENT 'INCIDENT/PROBLEM/CHANGE/REQUEST',
    `priority`         VARCHAR(16)   NOT NULL DEFAULT 'P3'      COMMENT 'P0-P3',
    `status`           VARCHAR(32)   NOT NULL DEFAULT 'OPEN'    COMMENT 'OPEN/IN_PROGRESS/PENDING/RESOLVED/CLOSED',
    `creator_id`       BIGINT        DEFAULT NULL,
    `assignee_id`      BIGINT        DEFAULT NULL,
    `related_alert_id` BIGINT        DEFAULT NULL,
    `channel`          VARCHAR(32)   DEFAULT NULL              COMMENT '来源渠道 LARK/WEB/CLI/AGENT',
    `tags_json`        JSON          DEFAULT NULL,
    `created_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `resolved_at`      DATETIME      DEFAULT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_status_priority` (`status`, `priority`),
    KEY `idx_creator` (`creator_id`),
    KEY `idx_assignee` (`assignee_id`),
    KEY `idx_related_alert` (`related_alert_id`),
    CONSTRAINT `fk_tickets_creator`  FOREIGN KEY (`creator_id`)       REFERENCES `users` (`id`) ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT `fk_tickets_assignee` FOREIGN KEY (`assignee_id`)      REFERENCES `users` (`id`) ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT `fk_tickets_alert`    FOREIGN KEY (`related_alert_id`) REFERENCES `alerts` (`id`)  ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工单表';

-- ---------------------------------------------------------------------
-- 6. 知识库表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `knowledge_bases` (
    `id`             BIGINT        NOT NULL AUTO_INCREMENT,
    `title`          VARCHAR(256)  NOT NULL,
    `description`    VARCHAR(1024) DEFAULT NULL COMMENT '知识库描述',
    `category`       VARCHAR(64)   DEFAULT NULL            COMMENT '分类：runbook/postmortem/faq/...',
    `content`        MEDIUMTEXT    NOT NULL                COMMENT '正文（支持 Markdown）',
    `content_type`   VARCHAR(16)   NOT NULL DEFAULT 'MARKDOWN',
    `source`         VARCHAR(64)   DEFAULT NULL            COMMENT '来源',
    `source_url`     VARCHAR(512)  DEFAULT NULL            COMMENT '原始链接',
    `tags_json`      JSON          DEFAULT NULL,
    `embedding_id`   VARCHAR(128)  DEFAULT NULL            COMMENT '向量数据库文档 ID',
    `embedding_qdrant_id` VARCHAR(64) DEFAULT NULL        COMMENT 'Qdrant point id',
    `creator_id`     BIGINT        DEFAULT NULL,
    `is_public`      TINYINT       NOT NULL DEFAULT 1,
    `view_count`     INT           NOT NULL DEFAULT 0,
    `content_hash`   CHAR(64)      DEFAULT NULL COMMENT '当前 Markdown 的 SHA-256',
    `indexed_hash`   CHAR(64)      DEFAULT NULL COMMENT '当前可检索修订的内容哈希',
    `active_revision` BIGINT       NOT NULL DEFAULT 0 COMMENT '当前可检索任务修订号',
    `index_status`   VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/INDEXING/INDEXED/FAILED/DELETING',
    `index_error`    VARCHAR(512)  DEFAULT NULL COMMENT '最近一次安全错误摘要',
    `indexed_at`     DATETIME      DEFAULT NULL COMMENT '最近一次成功切换时间',
    `created_at`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_category` (`category`),
    KEY `idx_embedding_id` (`embedding_id`),
    KEY `idx_embedding_qdrant` (`embedding_qdrant_id`),
    KEY `idx_creator` (`creator_id`),
    KEY `idx_creator_active` (`creator_id`, `active_revision`),
    CONSTRAINT `fk_knowledge_creator` FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库表';

-- ---------------------------------------------------------------------
-- 7. 模型配置表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `models` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT,
    `name`         VARCHAR(128) NOT NULL                COMMENT '显示名',
    `type`         VARCHAR(32)  NOT NULL DEFAULT 'LLM'   COMMENT 'LLM/EMBEDDING/RERANK',
    `provider`     VARCHAR(32)  NOT NULL DEFAULT 'ALIYUN_DASHSCOPE' COMMENT 'ALIYUN_DASHSCOPE/OPENAI/ANTHROPIC/SELF_HOSTED',
    `model_id`     VARCHAR(128) NOT NULL                COMMENT '平台上的真实模型 ID',
    `endpoint`     VARCHAR(256) DEFAULT NULL            COMMENT 'API Base URL（OpenAI 兼容）',
    `api_key_ref`  VARCHAR(256) DEFAULT NULL            COMMENT '引用的环境变量名（如 DASHSCOPE_API_KEY）',
    `config_json`  JSON         DEFAULT NULL            COMMENT '温度/top_p/最大 token 等',
    `status`       TINYINT      NOT NULL DEFAULT 1       COMMENT '1 启用 0 禁用',
    `creator_id`   BIGINT       DEFAULT NULL,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_type_provider` (`type`, `provider`),
    KEY `idx_status` (`status`),
    CONSTRAINT `fk_models_creator` FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型配置表';

-- ---------------------------------------------------------------------
-- 8. 任务表（AI 执行任务 + 后台作业）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `tasks` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT,
    `name`          VARCHAR(256)  NOT NULL,
    `task_type`     VARCHAR(32)   NOT NULL               COMMENT 'CHAT/SUMMARIZE/RUNBOOK_AID/ETL/VECTORIZE/...',
    `status`        VARCHAR(32)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED',
    `creator_id`    BIGINT        DEFAULT NULL,
    `related_id`    BIGINT        DEFAULT NULL            COMMENT '关联业务对象 ID（工单/告警/知识库等）',
    `related_type`  VARCHAR(32)   DEFAULT NULL,
    `model_id`      BIGINT        DEFAULT NULL            COMMENT '使用的 LLM 模型',
    `input_json`    JSON          DEFAULT NULL            COMMENT '输入参数/提示词',
    `output_json`   JSON          DEFAULT NULL            COMMENT '输出结果',
    `error_message` MEDIUMTEXT    DEFAULT NULL,
    `queue_name`    VARCHAR(64)   DEFAULT NULL            COMMENT 'RabbitMQ 队列名',
    `started_at`    DATETIME      DEFAULT NULL,
    `ended_at`      DATETIME      DEFAULT NULL,
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_status_type` (`status`, `task_type`),
    KEY `idx_creator` (`creator_id`),
    KEY `idx_related` (`related_type`, `related_id`),
    KEY `idx_created_at` (`created_at`),
    CONSTRAINT `fk_tasks_creator` FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE SET NULL ON UPDATE CASCADE,
    CONSTRAINT `fk_tasks_model`   FOREIGN KEY (`model_id`)   REFERENCES `models` (`id`)   ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 任务/后台作业表';

-- ---------------------------------------------------------------------
-- 9. 知识库分块表（RAG 检索单元）
--    与 knowledge_bases 一对多；数据库层 ON DELETE CASCADE 只清理 MySQL 行，
--    Qdrant 侧向量必须由应用在删除/重建时同步清理（vector_status 记录进度：PENDING/DELETING/INDEXED/FAILED）。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `knowledge_chunks` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `knowledge_id`    BIGINT       NOT NULL                COMMENT '关联 knowledge_bases.id',
    `revision`        BIGINT       NOT NULL DEFAULT 0      COMMENT '生成该块的任务修订号',
    `chunk_index`     INT          NOT NULL                COMMENT '文档内顺序，从 0 开始',
    `heading`         VARCHAR(256) DEFAULT NULL            COMMENT '所在标题路径',
    `content`         TEXT         NOT NULL                COMMENT '分块正文',
    `char_count`      INT          NOT NULL DEFAULT 0      COMMENT '字符数（估算 token 用）',
    `embedding_model` VARCHAR(64)  DEFAULT NULL            COMMENT '生成向量的模型，如 text-embedding-v4',
    `vector_id`       CHAR(36)     NOT NULL                COMMENT 'Qdrant point id（UUID）',
    `vector_status`   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DELETING/INDEXED/FAILED',
    `last_error`      VARCHAR(512) DEFAULT NULL COMMENT '最近向量处理错误摘要',
    `indexed_at`      DATETIME     DEFAULT NULL COMMENT 'Qdrant 写入确认时间',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_knowledge_revision_chunk` (`knowledge_id`, `revision`, `chunk_index`),
    UNIQUE KEY `uk_vector_id` (`vector_id`),
    KEY `idx_vector_status` (`vector_status`),
    KEY `idx_knowledge_revision_status` (`knowledge_id`, `revision`, `vector_status`),
    CONSTRAINT `fk_chunk_knowledge` FOREIGN KEY (`knowledge_id`)
        REFERENCES `knowledge_bases` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库分块（RAG 检索单元）';

-- 10. 可恢复的索引/向量删除任务；无外键是为了知识库删除后仍能完成 Qdrant 清理。
CREATE TABLE IF NOT EXISTS `knowledge_index_tasks` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '任务 ID，同时作为向量修订号',
    `knowledge_id` BIGINT NOT NULL COMMENT '知识库 ID；刻意无外键，删除后仍保留清理任务',
    `operation` VARCHAR(16) NOT NULL COMMENT 'INDEX/DELETE',
    `status` VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED',
    `stage` VARCHAR(24) NOT NULL DEFAULT 'CHUNKING' COMMENT 'CHUNKING/EMBEDDING/UPSERTING/CLEANUP/DELETING/DISCARDING/COMPLETED',
    `content_hash` CHAR(64) DEFAULT NULL,
    `attempts` INT NOT NULL DEFAULT 0,
    `max_attempts` INT NOT NULL DEFAULT 3,
    `error_message` VARCHAR(512) DEFAULT NULL,
    `next_retry_at` DATETIME DEFAULT NULL,
    `started_at` DATETIME DEFAULT NULL,
    `ended_at` DATETIME DEFAULT NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_task_status_retry` (`status`, `next_retry_at`),
    KEY `idx_task_knowledge_status` (`knowledge_id`, `status`),
    KEY `idx_task_updated` (`status`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='可恢复的 RAG 索引与向量删除任务';

-- ---------------------------------------------------------------------
-- 11. AI 诊断结果表（同时作为可靠诊断任务表）
--
--    可靠性设计：
--    - claim_token：执行所有权令牌（fencing），只有持有当前令牌的 Worker 才能写回结果；
--    - attempts / max_attempts / next_retry_at：最大重试次数与指数退避；
--    - active_flag：STORED 生成列，仅在 PENDING/RUNNING 时取 1，其余状态为 NULL；
--    - uk_diagnosis_alert_active(alert_id, active_flag)：NULL 不参与唯一性，
--      因此同一 alert 最多一条活跃任务，而 SUCCESS/FAILED 历史记录可保留多条。
--    要求 MySQL 8.0+（生成列 + 表达式索引语义）。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `diagnosis_results` (
    `id`                BIGINT        NOT NULL AUTO_INCREMENT,
    `alert_id`          BIGINT        NOT NULL                  COMMENT '关联告警',
    `creator_id`        BIGINT        DEFAULT NULL              COMMENT '归属用户',
    `source`            VARCHAR(16)   NOT NULL DEFAULT 'AUTO'   COMMENT 'AUTO/MANUAL',
    `status`            VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/TIMEOUT',
    `conclusion`        VARCHAR(1024) DEFAULT NULL              COMMENT '诊断结论',
    `possible_causes`   JSON          DEFAULT NULL              COMMENT '可能原因数组',
    `evidence`          JSON          DEFAULT NULL              COMMENT '证据数组',
    `steps`             JSON          DEFAULT NULL              COMMENT '排查步骤数组',
    `suggestions`       JSON          DEFAULT NULL              COMMENT '处理建议数组',
    `model`             VARCHAR(64)   DEFAULT NULL              COMMENT '使用的模型',
    `rag_hit`           TINYINT(1)    NOT NULL DEFAULT 0        COMMENT 'RAG 是否命中',
    `rag_refs`          JSON          DEFAULT NULL              COMMENT 'RAG 引用来源',
    `prompt_tokens`     INT           DEFAULT NULL,
    `completion_tokens` INT           DEFAULT NULL,
    `duration_ms`       INT           DEFAULT NULL              COMMENT '诊断耗时',
    `error_message`     VARCHAR(2048) DEFAULT NULL,
    `error_code`        VARCHAR(32)   DEFAULT NULL,
    `claim_token`       VARCHAR(64)   DEFAULT NULL              COMMENT '执行所有权令牌（fencing）',
    `attempts`          INT           NOT NULL DEFAULT 0,
    `max_attempts`      INT           NOT NULL DEFAULT 3        COMMENT '最大执行次数（达到后 FAILED）',
    `started_at`        DATETIME      DEFAULT NULL,
    `ended_at`          DATETIME      DEFAULT NULL,
    `next_retry_at`     DATETIME      DEFAULT NULL              COMMENT '下一次重试的最早时间',
    `created_at`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `active_flag`       TINYINT       GENERATED ALWAYS AS (
        CASE WHEN `status` IN ('PENDING', 'RUNNING') THEN 1 ELSE NULL END
    ) STORED COMMENT '活跃任务标记（唯一约束用）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_diagnosis_alert_active` (`alert_id`, `active_flag`),
    KEY `idx_alert_status` (`alert_id`, `status`),
    KEY `idx_creator` (`creator_id`),
    KEY `idx_created` (`created_at`),
    KEY `idx_status_next_retry` (`status`, `next_retry_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 诊断结果表';

-- ---------------------------------------------------------------------
-- 12. 事件聚合表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `incidents` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT,
    `title`            VARCHAR(256)  NOT NULL                COMMENT '事件标题',
    `description`      VARCHAR(2048) DEFAULT NULL            COMMENT '事件描述',
    `severity`         VARCHAR(16)   NOT NULL DEFAULT 'MINOR' COMMENT 'CRITICAL/MAJOR/MINOR',
    `status`           VARCHAR(16)   NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/INVESTIGATING/RESOLVED/CLOSED',
    `service`          VARCHAR(128)  DEFAULT NULL            COMMENT '主要受影响服务',
    `creator_id`       BIGINT        DEFAULT NULL            COMMENT '归属用户',
    `acknowledged_by`  BIGINT        DEFAULT NULL,
    `acknowledged_at`  DATETIME      DEFAULT NULL,
    `resolved_by`      BIGINT        DEFAULT NULL,
    `resolved_at`      DATETIME      DEFAULT NULL,
    `first_fired_at`   DATETIME      DEFAULT NULL            COMMENT '关联告警中最早的 started_at',
    `last_fired_at`    DATETIME      DEFAULT NULL,
    `alert_count`      INT           NOT NULL DEFAULT 0,
    `created_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_severity_status` (`severity`, `status`),
    KEY `idx_creator` (`creator_id`),
    KEY `idx_first_fired` (`first_fired_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='事件聚合表';

-- ---------------------------------------------------------------------
-- 13. 告警-事件关联表（一对一）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `alert_incidents` (
    `id`           BIGINT   NOT NULL AUTO_INCREMENT,
    `alert_id`     BIGINT   NOT NULL,
    `incident_id`  BIGINT   NOT NULL,
    `created_at`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert` (`alert_id`),
    KEY `idx_incident` (`incident_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='告警-事件关联（一对一）';

SET FOREIGN_KEY_CHECKS = 1;
