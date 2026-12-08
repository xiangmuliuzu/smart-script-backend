-- 作品授权定价档位（作者自定义定价类型）
-- 内置三档沿用原 key（non_exclusive/exclusive/adaptation），作者新增的档位使用 c 开头的自定义 key。
CREATE TABLE IF NOT EXISTS `sys_work_license_price` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `work_id` bigint NOT NULL COMMENT '作品ID',
  `license_key` varchar(32) NOT NULL COMMENT '授权类型标识',
  `license_name` varchar(32) NOT NULL COMMENT '授权类型名称（作者可改）',
  `price` decimal(12,2) NOT NULL COMMENT '授权价格（元）',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序',
  `create_time` datetime DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_work_license` (`work_id`, `license_key`),
  KEY `idx_work_sort` (`work_id`, `sort`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='作品授权定价档位';

-- 回填历史三档数据（可重复执行）
INSERT INTO `sys_work_license_price` (`work_id`, `license_key`, `license_name`, `price`, `sort`, `create_time`, `update_time`)
SELECT `work_id`, 'non_exclusive', '非独家授权', `price_non_exclusive`, 1, NOW(), NOW()
FROM `sys_work` WHERE `price_non_exclusive` IS NOT NULL AND `price_non_exclusive` > 0
ON DUPLICATE KEY UPDATE `price` = VALUES(`price`), `license_name` = VALUES(`license_name`), `update_time` = NOW();

INSERT INTO `sys_work_license_price` (`work_id`, `license_key`, `license_name`, `price`, `sort`, `create_time`, `update_time`)
SELECT `work_id`, 'exclusive', '独家授权', `price_exclusive`, 2, NOW(), NOW()
FROM `sys_work` WHERE `price_exclusive` IS NOT NULL AND `price_exclusive` > 0
ON DUPLICATE KEY UPDATE `price` = VALUES(`price`), `license_name` = VALUES(`license_name`), `update_time` = NOW();

INSERT INTO `sys_work_license_price` (`work_id`, `license_key`, `license_name`, `price`, `sort`, `create_time`, `update_time`)
SELECT `work_id`, 'adaptation', '改编授权', `price_adaptation`, 3, NOW(), NOW()
FROM `sys_work` WHERE `price_adaptation` IS NOT NULL AND `price_adaptation` > 0
ON DUPLICATE KEY UPDATE `price` = VALUES(`price`), `license_name` = VALUES(`license_name`), `update_time` = NOW();
