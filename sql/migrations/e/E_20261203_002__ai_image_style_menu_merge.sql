-- E 模块：生图画风管理并入「AI 运营配置 · 提示词配置」页签，取消独立菜单入口。
-- 接口权限串（content:aiStyle:*）不变：按钮权限行重挂到 AiOperations 菜单 5150 下，供角色勾选。

UPDATE sys_menu SET parent_id = 5150 WHERE menu_id IN (100006, 100007, 100008, 100009) AND parent_id = 100005;

-- 原来被授予画风页面的角色，继续授予 AiOperations 菜单，避免入口合并后权限断档。
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT rm.role_id, 5150 FROM sys_role_menu rm WHERE rm.menu_id = 100005;

DELETE FROM sys_role_menu WHERE menu_id = 100005;
DELETE FROM sys_menu WHERE menu_id = 100005;
