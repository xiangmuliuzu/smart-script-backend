-- =====================================================================
-- 作品角色增加「人物简介」列
--
-- 背景：作品详情「人物介绍」只展示头像与身份，缺少人物简介；
--      台账 characters 的「姓名：描述」中描述未被利用。
-- 变更：sys_work_character 增加 intro VARCHAR(500)。
-- 幂等：先查 information_schema，存在则跳过。
-- =====================================================================
SET @fail = 0;

SET @has_intro = (
  SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'sys_work_character'
    AND COLUMN_NAME = 'intro'
);
SET @has_table = (
  SELECT COUNT(1) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'sys_work_character'
);
SET @fail = @fail + IF(@has_table = 1, 0, 1);

SET @ddl = IF(@has_table = 1 AND @has_intro = 0,
  'ALTER TABLE sys_work_character ADD COLUMN intro VARCHAR(500) NULL COMMENT ''人物简介：台账姓名后的描述，作者可编辑'' AFTER role_type',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 校验列已存在
SET @fail = @fail + IF((
  SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'sys_work_character'
    AND COLUMN_NAME = 'intro'
) = 1, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
