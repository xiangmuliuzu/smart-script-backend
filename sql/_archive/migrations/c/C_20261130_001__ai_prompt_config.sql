-- ============================================================
-- C_20261130_001：AI 创作提示词配置表
-- 对应：管理端「ai创作skill和模型配置 · 提示词配置」tab
-- 说明：只建表；行数据由后端启动时按内置默认自动 seed（AiPromptService），
--       避免 SQL 与代码两处维护同一份长文案。
-- 执行：mysql -h ... -u ... < C_20261130_001__ai_prompt_config.sql
-- ============================================================

CREATE TABLE IF NOT EXISTS `sys_ai_prompt` (
  `prompt_id` bigint NOT NULL AUTO_INCREMENT COMMENT '提示词ID',
  `prompt_key` varchar(64) COLLATE utf8mb4_general_ci NOT NULL COMMENT '唯一编码（如 ai.write）',
  `prompt_name` varchar(120) COLLATE utf8mb4_general_ci NOT NULL COMMENT '展示名称',
  `capability` varchar(32) COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'write' COMMENT '能力分组：write/polish/outline/storyboard/batch/summary',
  `scene` varchar(16) COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'system' COMMENT '所在位置：system/user',
  `content` mediumtext COLLATE utf8mb4_general_ci COMMENT '可编辑内容（{{var}} 占位符）',
  `default_content` mediumtext COLLATE utf8mb4_general_ci COMMENT '默认内容（恢复默认用）',
  `variables` varchar(200) COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '可用占位符，逗号分隔',
  `locked` char(1) COLLATE utf8mb4_general_ci NOT NULL DEFAULT '1' COMMENT '1=与输出结构绑定 0=可自由改写',
  `status` char(1) COLLATE utf8mb4_general_ci NOT NULL DEFAULT '0' COMMENT '0启用 1停用（停用回落默认）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `remark` varchar(500) COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`prompt_id`) USING BTREE,
  UNIQUE KEY `uk_ai_prompt_key` (`prompt_key`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci ROW_FORMAT=DYNAMIC COMMENT='AI 创作提示词配置';

-- 自检：表存在且有唯一键
SELECT COUNT(*) AS ai_prompt_tables
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_ai_prompt';
