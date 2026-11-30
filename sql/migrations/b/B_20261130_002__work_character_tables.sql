-- =====================================================================
-- 作品角色 + 预置动漫头像：存量环境补建（幂等）
--
-- 适用：已经初始化过、但没有 sys_work_character / sys_avatar_preset 的库
--       （实测云端 script_platform_dev 缺这两张表，导致作品详情 500）。
-- 说明：全新库直接用 smartscript_full_init.sql 第 19 部分即可，无需本脚本。
-- 执行：mysql -h<主机> -u<账号> -p <库名> < 本文件
-- 校验：末行输出 PASS。
-- =====================================================================
SET @fail = 0;

CREATE TABLE IF NOT EXISTS `sys_work_character` (
  `character_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '角色ID',
  `work_id` BIGINT NOT NULL COMMENT '作品ID',
  `name` VARCHAR(50) NOT NULL COMMENT '姓名（与台账「姓名：」一致）',
  `alias` VARCHAR(100) DEFAULT NULL COMMENT '别名/称号',
  `role_type` VARCHAR(20) DEFAULT NULL COMMENT '角色类型：主角/配角/反派',
  `intro` VARCHAR(500) DEFAULT NULL COMMENT '人物简介：台账姓名后的描述，作者可编辑',
  `avatar_url` VARCHAR(500) DEFAULT NULL COMMENT '头像地址；空表示未设置',
  `avatar_source` VARCHAR(20) DEFAULT NULL COMMENT '头像来源：preset/upload',
  `sort_no` INT NOT NULL DEFAULT 0 COMMENT '排序（主角优先，其次台账出现顺序）',
  `status` CHAR(1) NOT NULL DEFAULT '0' COMMENT '状态：0启用 1停用（改名/删除留痕）',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`character_id`),
  UNIQUE KEY `uk_work_name` (`work_id`, `name`),
  KEY `idx_work_status` (`work_id`, `status`, `sort_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='作品角色与头像绑定';

CREATE TABLE IF NOT EXISTS `sys_avatar_preset` (
  `preset_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '预置头像ID',
  `code` VARCHAR(40) NOT NULL COMMENT '素材编码（唯一，对应 classpath 图片文件名）',
  `name` VARCHAR(50) NOT NULL COMMENT '展示名',
  `category` VARCHAR(20) NOT NULL COMMENT '分类：gufeng/xiaoyuan/xuanhuan',
  `url` VARCHAR(500) NOT NULL COMMENT '头像地址',
  `sort_no` INT NOT NULL DEFAULT 0 COMMENT '排序',
  `status` CHAR(1) NOT NULL DEFAULT '0' COMMENT '状态：0启用 1停用',
  PRIMARY KEY (`preset_id`),
  UNIQUE KEY `uk_preset_code` (`code`),
  KEY `idx_preset_status` (`status`, `sort_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='预置动漫头像库';

INSERT INTO `sys_avatar_preset` (`code`, `name`, `category`, `url`, `sort_no`, `status`) VALUES
('gufeng_01',   '青衫少年', 'gufeng',   '/api/v1/content/avatar-presets/gufeng_01/image',   1,  '0'),
('gufeng_02',   '月白剑客', 'gufeng',   '/api/v1/content/avatar-presets/gufeng_02/image',   2,  '0'),
('gufeng_03',   '簪花少女', 'gufeng',   '/api/v1/content/avatar-presets/gufeng_03/image',   3,  '0'),
('gufeng_04',   '素衣医女', 'gufeng',   '/api/v1/content/avatar-presets/gufeng_04/image',   4,  '0'),
('xiaoyuan_01', '白衫少年', 'xiaoyuan', '/api/v1/content/avatar-presets/xiaoyuan_01/image', 5,  '0'),
('xiaoyuan_02', '马尾学妹', 'xiaoyuan', '/api/v1/content/avatar-presets/xiaoyuan_02/image', 6,  '0'),
('xiaoyuan_03', '球场少年', 'xiaoyuan', '/api/v1/content/avatar-presets/xiaoyuan_03/image', 7,  '0'),
('xiaoyuan_04', '短发学姐', 'xiaoyuan', '/api/v1/content/avatar-presets/xiaoyuan_04/image', 8,  '0'),
('xuanhuan_01', '银发术士', 'xuanhuan', '/api/v1/content/avatar-presets/xuanhuan_01/image', 9,  '0'),
('xuanhuan_02', '赤瞳魔女', 'xuanhuan', '/api/v1/content/avatar-presets/xuanhuan_02/image', 10, '0'),
('xuanhuan_03', '玄甲战将', 'xuanhuan', '/api/v1/content/avatar-presets/xuanhuan_03/image', 11, '0'),
('xuanhuan_04', '灵狐少女', 'xuanhuan', '/api/v1/content/avatar-presets/xuanhuan_04/image', 12, '0')
ON DUPLICATE KEY UPDATE
  `name` = VALUES(`name`),
  `category` = VALUES(`category`),
  `url` = VALUES(`url`),
  `sort_no` = VALUES(`sort_no`),
  `status` = '0';

-- 校验：两表存在、intro 列存在、预置 12 条
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_work_character')=1, 0, 1);
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_avatar_preset')=1, 0, 1);
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_work_character' AND COLUMN_NAME='intro')=1, 0, 1);
SET @fail = @fail + IF((SELECT COUNT(1) FROM sys_avatar_preset WHERE status='0')>=12, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
