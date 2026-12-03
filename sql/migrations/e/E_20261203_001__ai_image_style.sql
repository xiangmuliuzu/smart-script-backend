-- E 模块：AI 生图画风提示词组
-- 画风（sys_ai_image_style）由管理端自建，每个画风挂一组 ai.image.* 提示词（sys_ai_image_style_prompt）。
-- 用户端三视图生成时可选画风；未选或该画风未配某 key 时回落内置默认提示词。

CREATE TABLE IF NOT EXISTS sys_ai_image_style (
    style_id    INT AUTO_INCREMENT PRIMARY KEY,
    style_name  VARCHAR(50)  NOT NULL COMMENT '画风名称，如 2D动漫/写实',
    status      CHAR(1)      NOT NULL DEFAULT '0' COMMENT '0启用 1停用',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '用户端下拉排序，小在前',
    remark      VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by   VARCHAR(64)  DEFAULT '',
    create_time DATETIME,
    update_by   VARCHAR(64)  DEFAULT '',
    update_time DATETIME,
    UNIQUE KEY uk_style_name (style_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'AI 生图画风';

CREATE TABLE IF NOT EXISTS sys_ai_image_style_prompt (
    id         INT AUTO_INCREMENT PRIMARY KEY,
    style_id   INT          NOT NULL COMMENT 'sys_ai_image_style.style_id',
    prompt_key VARCHAR(100) NOT NULL COMMENT '提示词编码，与内置 ai.image.* 同键',
    content    MEDIUMTEXT COMMENT '提示词原文，{{var}} 占位符由用户端渲染',
    UNIQUE KEY uk_style_prompt (style_id, prompt_key),
    KEY idx_style (style_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '画风提示词组（按 key 覆盖内置默认）';

-- 管理端菜单：挂在 AI 辅助父菜单 5006 下
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES (100005, '生图画风管理', 5006, 3, '/ai/image-style', 'system/AiImageStyle', '', '',
    1, 0, 'C', '0', '0', 'smartscript:ai:imageStyle', 'Magic', 'admin', NOW(), 'AI 生图画风与提示词组')
ON DUPLICATE KEY UPDATE menu_name = VALUES(menu_name);

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(100006, '画风查询', 100005, 1, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:aiStyle:list',   '#', 'admin', NOW(), ''),
(100007, '画风新增', 100005, 2, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:aiStyle:add',    '#', 'admin', NOW(), ''),
(100008, '画风编辑', 100005, 3, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:aiStyle:edit',   '#', 'admin', NOW(), ''),
(100009, '画风删除', 100005, 4, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:aiStyle:remove', '#', 'admin', NOW(), '')
ON DUPLICATE KEY UPDATE menu_name = VALUES(menu_name);
