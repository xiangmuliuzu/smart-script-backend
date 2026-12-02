-- =====================================================================
-- C 模块 · 合同内容版本化与修订留痕（编辑/签署并发控制）
--
-- 背景：合同允许买卖双方在双签前修改条款。现状只有状态 CAS，缺"内容代际"：
--   1. 一方改完条款，另一方屏幕上仍是旧 HTML 却可以直接签署（所见非所签）；
--   2. 双方同时编辑是静默 last-write-wins；
--   3. 修订历史无留痕，纠纷时无法证明"签署人所见即所签"。
-- 口径：
--   * sys_contract.content_version：条款内容代际，初始 0；仅在"修改合同内容"
--     写路径（条款编辑 / 上传PDF替换 / 切回模板 / 管理端改合同）递增；
--     签署落章重写 contract_content 属版式渲染，不递增。
--   * {buyer|seller}_sign_content_version：各方签署时锚定的内容版本（存证）。
--   * sys_contract_revision：每次内容 bump 前旧状态快照一行，可回放修订链。
-- 执行：python .local/apply_sql_file.py sql/migrations/c/C_20261202_001__contract_version.sql
--       verify 闸门为 summary：要求末行 PASS fail_cnt=0。
-- =====================================================================

SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;

-- ---------------------------------------------------------------------
-- 1. sys_contract 幂等加列
-- ---------------------------------------------------------------------
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_contract'
                     AND COLUMN_NAME = 'content_version');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE sys_contract ADD COLUMN content_version INT NOT NULL DEFAULT 0 COMMENT ''条款内容代际：内容修改写路径递增，签署锚定用'' AFTER clauses_text',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_contract'
                     AND COLUMN_NAME = 'buyer_sign_content_version');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE sys_contract ADD COLUMN buyer_sign_content_version INT DEFAULT NULL COMMENT ''买方签署时锚定的 content_version'' AFTER buyer_sign_time',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_contract'
                     AND COLUMN_NAME = 'seller_sign_content_version');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE sys_contract ADD COLUMN seller_sign_content_version INT DEFAULT NULL COMMENT ''卖方签署时锚定的 content_version'' AFTER seller_sign_time',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------
-- 2. sys_contract_revision 修订历史表（幂等建表）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_contract_revision` (
  `revision_id` bigint NOT NULL AUTO_INCREMENT,
  `contract_id` bigint NOT NULL,
  `content_version` int NOT NULL COMMENT '本次修改生效后的版本号',
  `prev_version` int NOT NULL COMMENT '修改前的版本号',
  `source` varchar(20) NOT NULL COMMENT 'clauses_edit/upload_pdf/switch_template/admin_update',
  `clauses_text` longtext COLLATE utf8mb4_general_ci COMMENT '生效后条款文本快照',
  `contract_content` longtext COLLATE utf8mb4_general_ci COMMENT '生效后正文HTML快照(uploaded件为空)',
  `operator_id` bigint DEFAULT NULL COMMENT '操作用户ID(管理端为空)',
  `operator_role` varchar(10) DEFAULT NULL COMMENT 'buyer/seller/admin',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`revision_id`) USING BTREE,
  UNIQUE KEY `uk_contract_version` (`contract_id`, `content_version`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci ROW_FORMAT=DYNAMIC COMMENT='合同条款修订历史（每次内容bump留一行快照）';

-- ---------------------------------------------------------------------
-- 3. 存量合同版本初始化：已有签署的合同把版本锚定设为当前 content_version
--    （加列默认 0，双方签署时间晚于最后一次内容变更，锚 0 即正确）。
-- ---------------------------------------------------------------------
UPDATE sys_contract
SET buyer_sign_content_version = content_version
WHERE buyer_sign_status = 1 AND buyer_sign_content_version IS NULL;

UPDATE sys_contract
SET seller_sign_content_version = content_version
WHERE seller_sign_status = 1 AND seller_sign_content_version IS NULL;

-- ---------------------------------------------------------------------
-- 4. verify 闸门
-- ---------------------------------------------------------------------
SET @cv_ok = (SELECT COUNT(*) FROM information_schema.COLUMNS
              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_contract'
                AND COLUMN_NAME = 'content_version');
SET @b_sv_ok = (SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_contract'
                  AND COLUMN_NAME = 'buyer_sign_content_version');
SET @s_sv_ok = (SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_contract'
                  AND COLUMN_NAME = 'seller_sign_content_version');
SET @rev_ok = (SELECT COUNT(*) FROM information_schema.TABLES
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_contract_revision');
SET @fail_cnt = 4 - ((@cv_ok = 1) + (@b_sv_ok = 1) + (@s_sv_ok = 1) + (@rev_ok = 1));

SELECT 'CHECK' AS check_result,
       CONCAT('content_version=', @cv_ok, ', buyer_sv=', @b_sv_ok,
              ', seller_sv=', @s_sv_ok, ', revision_table=', @rev_ok) AS detail;

SELECT 'FAIL' AS check_result,
       CONCAT('合同版本化未达预期：fail_cnt=', @fail_cnt) AS detail
WHERE @fail_cnt > 0;

SELECT 'PASS' AS check_result,
       'fail_cnt=0, 合同内容版本化与修订表已就绪' AS detail
WHERE @fail_cnt = 0;
