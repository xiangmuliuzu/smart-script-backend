-- 视频生成（火山方舟 Seedance）：记录任务、生成状态与成片地址；脚本可重复执行。
SET @fail = 0;

-- video_url
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'video_url');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN video_url varchar(1024) NULL COMMENT ''生成视频地址'' AFTER total_size',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'video_url') = 1, 0, 1);

-- generation_task_id
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_task_id');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN generation_task_id varchar(128) NULL COMMENT ''视频生成任务ID'' AFTER video_url',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_task_id') = 1, 0, 1);

-- generation_status
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_status');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN generation_status varchar(20) NULL COMMENT ''queued/running/succeeded/failed'' AFTER generation_task_id',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_status') = 1, 0, 1);

-- generation_error
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_error');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN generation_error varchar(500) NULL COMMENT ''生成失败原因'' AFTER generation_status',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'generation_error') = 1, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
