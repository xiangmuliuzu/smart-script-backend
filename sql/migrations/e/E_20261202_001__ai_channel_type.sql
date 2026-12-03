-- =====================================================================
-- E 模块 · sys_ai_channel 新增 channel_type（渠道用途）列
--
-- 背景：管理端「AI 渠道/模型配置」同时存放生文与生图渠道后，生文功能
--   （大纲、正文、导演等）的模型下拉与调用路由必须只取生文渠道，
--   生图渠道（如火山方舟 Seedream）不得混入。
-- 口径：
--   * channel_type VARCHAR(10) NOT NULL DEFAULT 'text'：text 生文 / image 生图。
--   * 加列幂等：information_schema 判列 + PREPARE 动态 DDL。
--   * 存量渠道全部为 text（默认值即达成）；火山方舟生图渠道回填为 image。
-- 执行：python .local/apply_sql_file.py sql/migrations/e/E_20261202_001__ai_channel_type.sql
--       verify 闸门为 summary：要求末行 PASS fail_cnt=0。
-- =====================================================================

SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;

-- ---------------------------------------------------------------------
-- 1. 幂等加列
-- ---------------------------------------------------------------------
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_ai_channel'
                     AND COLUMN_NAME = 'channel_type');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE sys_ai_channel ADD COLUMN channel_type VARCHAR(10) NOT NULL DEFAULT ''text'' COMMENT ''渠道用途：text生文 image生图'' AFTER provider',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------
-- 2. 回填：方舟 Seedream 生图渠道置为 image（按名称与模型双重兜底）
-- ---------------------------------------------------------------------
UPDATE sys_ai_channel
SET channel_type = 'image', update_time = NOW()
WHERE channel_name = '火山方舟·生图' OR models LIKE '%seedream%';

-- ---------------------------------------------------------------------
-- 3. verify 闸门
-- ---------------------------------------------------------------------
SET @col_ok = (SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_ai_channel'
                 AND COLUMN_NAME = 'channel_type');
SET @img_ok = (SELECT COUNT(*) FROM sys_ai_channel
               WHERE channel_type = 'image' AND models LIKE '%seedream%');
SET @text_ok = (SELECT COUNT(*) FROM sys_ai_channel
                WHERE channel_type = 'text');
SET @fail_cnt = 3 - ((@col_ok = 1) + (@img_ok >= 1) + (@text_ok >= 1));

SELECT 'CHECK' AS check_result,
       CONCAT('col=', @col_ok, ', image=', @img_ok, ', text=', @text_ok) AS detail;

SELECT 'FAIL' AS check_result,
       CONCAT('channel_type 未达预期：col=', @col_ok,
              ', image=', @img_ok, ', text=', @text_ok) AS detail
WHERE @fail_cnt > 0;

SELECT 'PASS' AS check_result,
       'fail_cnt=0, channel_type 已就绪，生图渠道已回填 image' AS detail
WHERE @fail_cnt = 0;
