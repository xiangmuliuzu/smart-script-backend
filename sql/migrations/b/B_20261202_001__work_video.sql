-- =====================================================================
-- 创作者成片（视频模块）：存量环境补建（幂等）
--
-- 适用：已经初始化过、但没有 sys_work_video 系列的库
--       （区别于剧本 sys_work，成片为独立聚合）。
-- 说明：全新库直接用 smartscript_full_init.sql 即可，无需本脚本。
-- 执行：mysql -h<主机> -u<账号> -p <库名> < 本文件
-- 校验：末行输出 PASS。
-- =====================================================================
SET @fail = 0;

CREATE TABLE IF NOT EXISTS `sys_work_video` (
  `video_id` bigint NOT NULL AUTO_INCREMENT COMMENT '视频ID',
  `video_no` varchar(32) COLLATE utf8mb4_general_ci NOT NULL COMMENT '业务编号，如 VD202612020001',
  `work_id` bigint DEFAULT NULL COMMENT '关联剧本ID',
  `owner_id` bigint NOT NULL COMMENT '创作者用户ID',
  `title` varchar(100) COLLATE utf8mb4_general_ci NOT NULL COMMENT '视频名称',
  `cover_url` varchar(500) COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '封面地址',
  `summary` varchar(1000) COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '简介',
  `status` varchar(20) COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'draft' COMMENT 'draft/reviewing/approved/revision/rejected/published/offline',
  `duration_seconds` int NOT NULL DEFAULT '0' COMMENT '预计总时长（秒）',
  `episode_count` int NOT NULL DEFAULT '0' COMMENT '集数',
  `total_size` bigint NOT NULL DEFAULT '0' COMMENT '总文件大小（字节）',
  `current_version_id` bigint DEFAULT NULL COMMENT '当前版本ID',
  `latest_review_id` bigint DEFAULT NULL COMMENT '最近一次审核记录ID',
  `published_at` datetime DEFAULT NULL COMMENT '发布时间',
  `create_by` varchar(64) COLLATE utf8mb4_general_ci DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `update_by` varchar(64) COLLATE utf8mb4_general_ci DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  `remark` varchar(500) COLLATE utf8mb4_general_ci DEFAULT NULL,
  `is_deleted` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`video_id`) USING BTREE,
  UNIQUE KEY `uk_video_no` (`video_no`) USING BTREE,
  KEY `idx_owner_status` (`owner_id`,`is_deleted`,`status`) USING BTREE,
  KEY `idx_work` (`work_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='创作者成片';

CREATE TABLE IF NOT EXISTS `sys_work_video_episode` (
  `video_episode_id` bigint NOT NULL AUTO_INCREMENT,
  `video_id` bigint NOT NULL,
  `episode_no` int NOT NULL COMMENT '集号，从1开始',
  `title` varchar(100) COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '分集标题',
  `source_chapter_id` bigint DEFAULT NULL COMMENT '来源剧本章节ID',
  `storyboard_count` int NOT NULL DEFAULT '0' COMMENT '关联分镜数',
  `status` varchar(20) COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'structured' COMMENT 'structured；预留 uploading/ready/failed',
  `duration_seconds` int NOT NULL DEFAULT '0' COMMENT '预计时长（秒）',
  `object_key` varchar(255) COLLATE utf8mb4_general_ci DEFAULT NULL,
  `file_url` varchar(500) COLLATE utf8mb4_general_ci DEFAULT NULL,
  `file_size` bigint NOT NULL DEFAULT '0',
  `sort_no` int NOT NULL DEFAULT '0',
  `create_time` datetime DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`video_episode_id`) USING BTREE,
  UNIQUE KEY `uk_video_ep` (`video_id`,`episode_no`) USING BTREE,
  KEY `idx_video` (`video_id`,`sort_no`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='成片分集';

CREATE TABLE IF NOT EXISTS `sys_work_video_version` (
  `version_id` bigint NOT NULL AUTO_INCREMENT,
  `video_id` bigint NOT NULL,
  `version_no` int NOT NULL COMMENT 'v1/v2 的数字部分',
  `note` varchar(500) COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '版本说明',
  `manifest_json` json DEFAULT NULL COMMENT '该版本集列表快照',
  `created_by` bigint NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`version_id`) USING BTREE,
  UNIQUE KEY `uk_video_version` (`video_id`,`version_no`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='成片版本记录';

-- 校验：三张表存在
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_work_video')=1, 0, 1);
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_work_video_episode')=1, 0, 1);
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='sys_work_video_version')=1, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
