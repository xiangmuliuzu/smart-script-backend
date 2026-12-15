-- 存量库升级：视频关联镜头（shot_no / shot_text）增量脚本
-- 适用于已初始化的数据库；全新空库直接跑 smartscript_full_init.sql 即可（已含这两列）。
-- 幂等说明：列已存在时请跳过对应 ADD COLUMN（MySQL 8.0 无 IF NOT EXISTS for ADD COLUMN 的通用写法，重复执行会报错，属正常现象）。
-- 存量视频（有来源分镜、镜头未分配）的 shot_no 一次性回填为 1；shot_text 快照由后端在读取时按来源分镜回填。

ALTER TABLE sys_work_video ADD COLUMN shot_no int DEFAULT NULL COMMENT '来源镜头号（分镜内从1起，自由创作为空）';
ALTER TABLE sys_work_video ADD COLUMN shot_text varchar(1000) DEFAULT NULL COMMENT '来源镜头内容快照';

UPDATE sys_work_video SET shot_no = 1 WHERE shot_no IS NULL AND source_storyboard_id IS NOT NULL AND is_deleted = 0;
