-- =====================================================================
-- 第六阶段：告警 / 事件基线结构迁移（旧库升级，可重复执行）
--
-- 适用场景：
--   已有 aiops_assistant 库，但缺少 Stage 6-9 引入的 alerts 新列与
--   incidents / alert_incidents 表。全新数据库请直接执行 schema.sql，
--   不要执行本脚本。
--
-- 数据库版本要求：MySQL 8.0+（项目基线 8.0.26）。
--
-- 执行顺序：
--   1) V4__rag_indexing.sql                 （RAG 索引）
--   2) V5__diagnosis_reliability.sql        （Diagnosis 可靠性）
--   3) V6__alerts_incidents_baseline.sql    （本脚本：告警 / 事件基线）
--
-- 安全约束：
--   - 不 DROP 表、不删除任何历史记录；
--   - 所有列 / 索引先查 information_schema，可重复执行；
--   - 历史 alerts 行在新增 fingerprint 后取默认空串；正常 Alertmanager
--     fingerprint 为非空哈希，不会与历史空值冲突。如需回填历史指纹，
--     请按业务规则人工处理，本脚本不修改业务数据。
-- =====================================================================
USE aiops_assistant;

SET NAMES utf8mb4;

DELIMITER $$

DROP PROCEDURE IF EXISTS base_add_column $$
CREATE PROCEDURE base_add_column(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_ddl TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN ', p_ddl);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$

DROP PROCEDURE IF EXISTS base_add_index $$
CREATE PROCEDURE base_add_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_ddl TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND INDEX_NAME = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD ', p_ddl);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$

-- ---------------------------------------------------------------------
-- alerts：Stage 6-9 新增列与索引
-- ---------------------------------------------------------------------
CALL base_add_column('alerts', 'fingerprint',
    '`fingerprint` VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''告警唯一指纹（Alertmanager fingerprint）''') $$
CALL base_add_column('alerts', 'service',
    '`service` VARCHAR(128) NULL COMMENT ''所属服务''') $$
CALL base_add_column('alerts', 'creator_id',
    '`creator_id` BIGINT NULL COMMENT ''告警归属用户（手动创建）''') $$
CALL base_add_column('alerts', 'acknowledged_by',
    '`acknowledged_by` BIGINT NULL COMMENT ''ACK 操作人''') $$
CALL base_add_column('alerts', 'acknowledged_at',
    '`acknowledged_at` DATETIME NULL COMMENT ''ACK 时间''') $$
CALL base_add_column('alerts', 'resolved_by',
    '`resolved_by` BIGINT NULL COMMENT ''手动 Resolve 操作人''') $$
CALL base_add_column('alerts', 'annotations_json',
    '`annotations_json` JSON NULL COMMENT ''告警注解（Alertmanager annotations）''') $$
CALL base_add_column('alerts', 'raw_data_json',
    '`raw_data_json` JSON NULL COMMENT ''原始告警事件数据''') $$
CALL base_add_column('alerts', 'generator_url',
    '`generator_url` VARCHAR(512) NULL COMMENT ''Alertmanager generatorURL''') $$

CALL base_add_index('alerts', 'idx_fingerprint',
    'KEY `idx_fingerprint` (`fingerprint`)') $$
CALL base_add_index('alerts', 'idx_creator_status',
    'KEY `idx_creator_status` (`creator_id`, `status`)') $$

-- ---------------------------------------------------------------------
-- incidents / alert_incidents：事件聚合结构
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='事件聚合表' $$

CREATE TABLE IF NOT EXISTS `alert_incidents` (
    `id`           BIGINT   NOT NULL AUTO_INCREMENT,
    `alert_id`     BIGINT   NOT NULL,
    `incident_id`  BIGINT   NOT NULL,
    `created_at`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_alert` (`alert_id`),
    KEY `idx_incident` (`incident_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='告警-事件关联（一对一）' $$

-- 清理临时存储过程
DROP PROCEDURE IF EXISTS base_add_column $$
DROP PROCEDURE IF EXISTS base_add_index $$
DELIMITER ;
