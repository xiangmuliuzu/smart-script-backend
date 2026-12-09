-- B 模块：生成视频的风格提示词模板
-- 管理端维护模板（名称/简介/提示词/排序/状态）；用户端与 APP 优先读取启用模板，接口不可用时回落本地内置模板。
-- 内置六套模板作为初始数据种入，管理端可直接改名、改词、下线或新增。

CREATE TABLE IF NOT EXISTS sys_video_style_template (
    template_id   INT AUTO_INCREMENT PRIMARY KEY,
    template_name VARCHAR(50)   NOT NULL COMMENT '模板名称，如 电影写实',
    summary       VARCHAR(200)  NOT NULL DEFAULT '' COMMENT '一句话简介，展示在选择卡片上',
    prompt        TEXT          NOT NULL COMMENT '套用后写入提示词框的正文',
    status        CHAR(1)       NOT NULL DEFAULT '0' COMMENT '0启用 1停用',
    sort          INT           NOT NULL DEFAULT 0 COMMENT '排序，小在前',
    remark        VARCHAR(255)  DEFAULT '' COMMENT '备注',
    create_by     VARCHAR(64)   DEFAULT '',
    create_time   DATETIME,
    update_by     VARCHAR(64)   DEFAULT '',
    update_time   DATETIME,
    UNIQUE KEY uk_template_name (template_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '视频生成风格提示词模板';

-- 初始六套内置模板；管理端后续修改不会被重跑脚本覆盖（按名称去重跳过）。
INSERT IGNORE INTO sys_video_style_template(template_name, summary, prompt, status, sort, create_by, create_time, update_by, update_time)
VALUES
('电影写实', '自然光、浅景深、胶片质感',
 '电影写实风格：自然光照明，浅景深，35mm 胶片质感，柔和的高光与细腻的暗部层次，人物肤色真实，色调略偏冷，带轻微颗粒感；镜头平稳，构图讲究，突出人物情绪与场景氛围。',
 '0', 10, 'admin', NOW(), 'admin', NOW()),
('水墨国风', '墨色晕染、大量留白的东方美学',
 '水墨国风风格：画面如宣纸上的水墨写意，墨色浓淡晕染，大量留白，青绿与墨黑点缀，山石、云雾、衣袂线条流动；镜头缓慢推移，节奏从容，气氛空灵淡远。',
 '0', 20, 'admin', NOW(), 'admin', NOW()),
('日系动画', '清爽明亮的赛璐璐动画质感',
 '日系动画风格：赛璐璐上色的清爽画面，明快通透的色彩，柔和高光与边缘光，天空云层与光影通透，背景细节丰富；运镜轻快，人物表情生动，整体带一点治愈感。',
 '0', 30, 'admin', NOW(), 'admin', NOW()),
('3D 动画', '圆润造型、柔和打光的立体动画',
 '3D 动画风格：角色造型圆润可爱，材质细腻，PBR 渲染，柔和的三点布光与环境光遮蔽，色彩饱和但不过分鲜艳；镜头流畅，运动带轻微弹性，适合合家欢与奇幻题材。',
 '0', 40, 'admin', NOW(), 'admin', NOW()),
('黑色电影', '高反差黑白、硬光与阴影',
 '黑色电影风格：高反差黑白影调，硬光从侧面或百叶窗切入，大面积阴影与微光勾勒轮廓，雾气与雨幕增强氛围，构图低角度、有压迫感；节奏克制，悬念感强。',
 '0', 50, 'admin', NOW(), 'admin', NOW()),
('纪实纪录', '手持跟拍、自然光、真实临场感',
 '纪实纪录风格：手持镜头轻微晃动跟拍，自然光与环境光，画面真实不修饰，色彩接近现实，保留环境声氛围；剪辑自然，像是在场记录正在发生的事。',
 '0', 60, 'admin', NOW(), 'admin', NOW());

-- 管理端入口沿用既有结构：ai创作skill和模型配置(5150) → 提示词配置 → 生视频风格模板（内嵌 tab，不新增页面菜单）
-- 仅补权限按钮，供非超管角色按菜单授权，与 画风 的 content:aiStyle:* 按钮同层。
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(100011, '视频风格模板查询', 5150, 4, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:videoStyle:list',   '#', 'admin', NOW(), '视频生成风格模板'),
(100012, '视频风格模板新增', 5150, 5, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:videoStyle:add',    '#', 'admin', NOW(), ''),
(100013, '视频风格模板编辑', 5150, 6, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:videoStyle:edit',   '#', 'admin', NOW(), ''),
(100014, '视频风格模板删除', 5150, 7, '', NULL, NULL, '', 1, 0, 'F', '0', '0', 'content:videoStyle:remove', '#', 'admin', NOW(), '')
ON DUPLICATE KEY UPDATE menu_name = VALUES(menu_name), perms = VALUES(perms), parent_id = VALUES(parent_id);
