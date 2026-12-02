-- =====================================================================
-- 第五阶段：Diagnosis 可靠性修复迁移（旧库升级脚本，可重复执行）
--
-- 适用场景：
--   已有 aiops_assistant 库、需要对 diagnosis_results 表做增量升级的旧环境。
--   全新数据库请直接执行 schema.sql，不要执行本脚本。
--
-- 数据库版本要求：
--   MySQL 8.0+（推荐 8.0.26）。
--   本脚本使用 STORED 生成列 + 唯一索引实现“同一 alert 最多一个活跃任务”，
--   该语义依赖 MySQL 8.0 对生成列与 NULL 唯一性的处理方式。
--
-- 执行顺序（相对项目根目录，PowerShell 管道方式）：
--   1) V4__rag_indexing.sql              （第四阶段 RAG 增量）
--   2) V5__diagnosis_reliability.sql     （本脚本）
--
-- 安全约束：
--   - 不 DROP 表、不删除任何历史记录；
--   - 所有列/索引变更先查 information_schema，可重复执行；
--   - 迁移前检查同一 alert 是否存在多条 PENDING/RUNNING 任务：
--     若存在，脚本输出冲突数据并立即终止（SIGNAL SQLSTATE 45000），
--     不会自动删除或修改任何记录，需人工处理冲突后重试。
-- =====================================================================
USE aiops_assistant;

SET NAMES utf8mb4;

DELIMITER $$

-- ---------------------------------------------------------------------
-- 版本检查
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS diag_assert_mysql8 $$
CREATE PROCEDURE diag_assert_mysql8()
BEGIN
    IF (CAST(SUBSTRING_INDEX(VERSION(), '.', 1) AS UNSIGNED) < 8) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '本迁移要求 MySQL 8.0+（推荐 8.0.26），当前版本不满足';
    END IF;
END $$

-- ---------------------------------------------------------------------
-- 幂等 DDL 工具
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS diag_add_column $$
CREATE PROCEDURE diag_add_column(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_ddl TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN ', p_ddl);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END $$

DROP PROCEDURE IF EXISTS diag_add_index $$
CREATE PROCEDURE diag_add_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_ddl TEXT)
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
-- 重复活跃任务检查：存在即终止迁移
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS diag_assert_no_duplicate_active $$
CREATE PROCEDURE diag_assert_no_duplicate_active()
BEGIN
    DECLARE v_conflicts INT DEFAULT 0;
    SELECT COUNT(*) INTO v_conflicts FROM (
        SELECT alert_id
        FROM diagnosis_results
        WHERE status IN ('PENDING', 'RUNNING')
        GROUP BY alert_id
        HAVING COUNT(*) > 1
    ) t;
    IF v_conflicts > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = '检测到同一 alert_id 存在多条 PENDING/RUNNING 诊断任务，迁移已终止；请人工处理上方冲突数据后重试（脚本不会自动删除或修改任何记录）';
    END IF;
END $$

-- ---------------------------------------------------------------------
-- active_flag 生成列：确保为 STORED 且表达式与 MySQL 8.0.26 实际结构一致
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS diag_ensure_active_flag $$
CREATE PROCEDURE diag_ensure_active_flag()
BEGIN
    DECLARE v_exists INT DEFAULT 0;
    DECLARE v_extra VARCHAR(128) DEFAULT NULL;
    DECLARE v_expr LONGTEXT DEFAULT NULL;

    SELECT COUNT(*) INTO v_exists FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'diagnosis_results' AND COLUMN_NAME = 'active_flag';

    IF v_exists = 0 THEN
        ALTER TABLE `diagnosis_results` ADD COLUMN `active_flag` TINYINT
            GENERATED ALWAYS AS (CASE WHEN `status` IN ('PENDING', 'RUNNING') THEN 1 ELSE NULL END) STORED
            COMMENT '活跃任务标记（唯一约束用）';
    ELSE
        SELECT EXTRA, GENERATION_EXPRESSION INTO v_extra, v_expr FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'diagnosis_results' AND COLUMN_NAME = 'active_flag';

        IF v_extra NOT LIKE '%STORED GENERATED%'
           OR v_expr IS NULL
           OR UPPER(v_expr) NOT LIKE '%PENDING%'
           OR UPPER(v_expr) NOT LIKE '%RUNNING%' THEN
            -- 生成列被唯一索引引用，先移除依赖再重建
            IF EXISTS (
                SELECT 1 FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'diagnosis_results'
                  AND INDEX_NAME = 'uk_diagnosis_alert_active'
            ) THEN
                ALTER TABLE `diagnosis_results` DROP INDEX `uk_diagnosis_alert_active`;
            END IF;
            ALTER TABLE `diagnosis_results` DROP COLUMN `active_flag`;
            ALTER TABLE `diagnosis_results` ADD COLUMN `active_flag` TINYINT
                GENERATED ALWAYS AS (CASE WHEN `status` IN ('PENDING', 'RUNNING') THEN 1 ELSE NULL END) STORED
                COMMENT '活跃任务标记（唯一约束用）';
        END IF;
    END IF;
END $$

-- ---------------------------------------------------------------------
-- 唯一索引：同一 alert 最多一条活跃任务；非唯一或缺失时重建
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS diag_ensure_unique_active_index $$
CREATE PROCEDURE diag_ensure_unique_active_index()
BEGIN
    DECLARE v_non_unique INT DEFAULT NULL;

    SELECT NON_UNIQUE INTO v_non_unique FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'diagnosis_results'
      AND INDEX_NAME = 'uk_diagnosis_alert_active'
    LIMIT 1;

    IF v_non_unique IS NULL THEN
        ALTER TABLE `diagnosis_results`
            ADD UNIQUE KEY `uk_diagnosis_alert_active` (`alert_id`, `active_flag`);
    ELSEIF v_non_unique <> 0 THEN
        ALTER TABLE `diagnosis_results` DROP INDEX `uk_diagnosis_alert_active`;
        ALTER TABLE `diagnosis_results`
            ADD UNIQUE KEY `uk_diagnosis_alert_active` (`alert_id`, `active_flag`);
    END IF;
END $$

-- =====================================================================
-- 执行
-- =====================================================================
CALL diag_assert_mysql8() $$

-- 0) 若旧环境完全没有 diagnosis_results（早期未建该表），先按最新结构创建。
--    已存在时不改变任何现有数据。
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 诊断结果表' $$

-- 1) 迁移前冲突检查：先输出冲突数据，再由存储过程终止（不修改任何记录）
SELECT alert_id,
       COUNT(*)                          AS active_count,
       GROUP_CONCAT(id ORDER BY id)      AS diagnosis_ids
FROM diagnosis_results
WHERE status IN ('PENDING', 'RUNNING')
GROUP BY alert_id
HAVING COUNT(*) > 1 $$

CALL diag_assert_no_duplicate_active() $$

-- 2) 幂等补充可靠性字段（不假设第一轮 ALTER 已执行；不修改已有业务字段含义与类型）
CALL diag_add_column('diagnosis_results', 'claim_token',
    '`claim_token` VARCHAR(64) NULL COMMENT ''执行所有权令牌（fencing）''') $$
CALL diag_add_column('diagnosis_results', 'attempts',
    '`attempts` INT NOT NULL DEFAULT 0') $$
CALL diag_add_column('diagnosis_results', 'max_attempts',
    '`max_attempts` INT NOT NULL DEFAULT 3 COMMENT ''最大执行次数（达到后 FAILED）''') $$
CALL diag_add_column('diagnosis_results', 'next_retry_at',
    '`next_retry_at` DATETIME NULL COMMENT ''下一次重试的最早时间''') $$
CALL diag_add_column('diagnosis_results', 'started_at',
    '`started_at` DATETIME NULL') $$
CALL diag_add_column('diagnosis_results', 'ended_at',
    '`ended_at` DATETIME NULL') $$
CALL diag_add_column('diagnosis_results', 'error_code',
    '`error_code` VARCHAR(32) NULL') $$

-- 3) 生成列 active_flag
CALL diag_ensure_active_flag() $$

-- 4) 唯一索引与查询索引
CALL diag_ensure_unique_active_index() $$
CALL diag_add_index('diagnosis_results', 'idx_alert_status',
    'KEY `idx_alert_status` (`alert_id`, `status`)') $$
CALL diag_add_index('diagnosis_results', 'idx_creator',
    'KEY `idx_creator` (`creator_id`)') $$
CALL diag_add_index('diagnosis_results', 'idx_created',
    'KEY `idx_created` (`created_at`)') $$
CALL diag_add_index('diagnosis_results', 'idx_status_next_retry',
    'KEY `idx_status_next_retry` (`status`, `next_retry_at`)') $$

-- 5) 清理临时存储过程
DROP PROCEDURE IF EXISTS diag_assert_mysql8 $$
DROP PROCEDURE IF EXISTS diag_add_column $$
DROP PROCEDURE IF EXISTS diag_add_index $$
DROP PROCEDURE IF EXISTS diag_assert_no_duplicate_active $$
DROP PROCEDURE IF EXISTS diag_ensure_active_flag $$
DROP PROCEDURE IF EXISTS diag_ensure_unique_active_index $$
DELIMITER ;
