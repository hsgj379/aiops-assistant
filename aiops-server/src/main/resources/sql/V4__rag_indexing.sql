-- 第四阶段 RAG 索引元数据迁移。可重复执行；只新增列、索引和任务表，不改写业务行。
USE aiops_assistant;

DELIMITER $$
DROP PROCEDURE IF EXISTS rag_add_column $$
CREATE PROCEDURE rag_add_column(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_ddl TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN ', p_ddl);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$
DROP PROCEDURE IF EXISTS rag_drop_index $$
CREATE PROCEDURE rag_drop_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64))
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND INDEX_NAME = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` DROP INDEX `', p_index, '`');
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$
DROP PROCEDURE IF EXISTS rag_add_index $$
CREATE PROCEDURE rag_add_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_ddl TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND INDEX_NAME = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD ', p_ddl);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$

CALL rag_add_column('knowledge_bases', 'description', '`description` VARCHAR(1024) NULL COMMENT ''知识库描述''') $$
CALL rag_add_column('knowledge_bases', 'content_hash', '`content_hash` CHAR(64) NULL COMMENT ''当前 Markdown 的 SHA-256''') $$
CALL rag_add_column('knowledge_bases', 'indexed_hash', '`indexed_hash` CHAR(64) NULL COMMENT ''当前可检索修订的内容哈希''') $$
CALL rag_add_column('knowledge_bases', 'active_revision', '`active_revision` BIGINT NOT NULL DEFAULT 0 COMMENT ''当前可检索任务修订号''') $$
CALL rag_add_column('knowledge_bases', 'index_status', '`index_status` VARCHAR(16) NOT NULL DEFAULT ''PENDING'' COMMENT ''PENDING/INDEXING/INDEXED/FAILED/DELETING''') $$
CALL rag_add_column('knowledge_bases', 'index_error', '`index_error` VARCHAR(512) NULL COMMENT ''最近一次安全错误摘要''') $$
CALL rag_add_column('knowledge_bases', 'indexed_at', '`indexed_at` DATETIME NULL COMMENT ''最近一次成功切换时间''') $$
CALL rag_add_index('knowledge_bases', 'idx_creator_active', 'KEY `idx_creator_active` (`creator_id`, `active_revision`)') $$

CALL rag_add_column('knowledge_chunks', 'revision', '`revision` BIGINT NOT NULL DEFAULT 0 COMMENT ''生成该块的任务修订号''') $$
CALL rag_add_column('knowledge_chunks', 'last_error', '`last_error` VARCHAR(512) NULL COMMENT ''最近向量处理错误摘要''') $$
CALL rag_add_column('knowledge_chunks', 'indexed_at', '`indexed_at` DATETIME NULL COMMENT ''Qdrant 写入确认时间''') $$
CALL rag_add_index('knowledge_chunks', 'uk_knowledge_revision_chunk', 'UNIQUE KEY `uk_knowledge_revision_chunk` (`knowledge_id`, `revision`, `chunk_index`)') $$
CALL rag_drop_index('knowledge_chunks', 'uk_knowledge_chunk') $$
CALL rag_add_index('knowledge_chunks', 'idx_knowledge_revision_status', 'KEY `idx_knowledge_revision_status` (`knowledge_id`, `revision`, `vector_status`)') $$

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='可恢复的 RAG 索引与向量删除任务'$$

ALTER TABLE `knowledge_index_tasks`
    MODIFY COLUMN `stage` VARCHAR(24) NOT NULL DEFAULT 'CHUNKING'
    COMMENT 'CHUNKING/EMBEDDING/UPSERTING/CLEANUP/DELETING/DISCARDING/COMPLETED'$$

DROP PROCEDURE IF EXISTS rag_add_column $$
DROP PROCEDURE IF EXISTS rag_drop_index $$
DROP PROCEDURE IF EXISTS rag_add_index $$
DELIMITER ;
