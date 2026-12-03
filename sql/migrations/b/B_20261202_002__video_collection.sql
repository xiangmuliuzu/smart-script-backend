-- 视频合集：一条视频记录来源分镜与来源章节；脚本可重复执行。
-- MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，这里用 information_schema 判断后动态执行。
SET @fail = 0;

-- 1) source_storyboard_id
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_storyboard_id');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN source_storyboard_id bigint NULL COMMENT ''来源分镜ID'' AFTER work_id',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_storyboard_id') = 1, 0, 1);

-- 2) source_chapter_id
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_chapter_id');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN source_chapter_id bigint NULL COMMENT ''来源章节ID'' AFTER source_storyboard_id',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_chapter_id') = 1, 0, 1);

-- 3) idx_work_storyboard
SET @exists = (SELECT COUNT(1) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND INDEX_NAME = 'idx_work_storyboard');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD INDEX idx_work_storyboard (work_id, source_storyboard_id)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- STATISTICS 每个索引列一行，复合索引这里会有 2 行，只能判 >0
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND INDEX_NAME = 'idx_work_storyboard') > 0, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
