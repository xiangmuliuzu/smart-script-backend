-- E 模块：生图提示词去掉 {{style}} / {{notes}} 占位符，画风与补充要求改由客户端追加到提示词末尾
-- 背景：画风模板常写成整行且以「补充要求：{{notes}}」结尾，旧渲染器按「整行以冒号结尾」删空行，
-- 用户不填补充说明时整条提示词被吃掉，服务端报「提示词不能为空」。
-- 现在模板正文不再承载画风/补充要求，两行由 PC 用户端与 App 在渲染后追加（模板里已写过同名标签则不重复追加）。
-- 幂等：只改仍带占位符的行；负向词按画风名补齐，已存在不覆盖。

-- ========== 1. 画风组提示词（sys_ai_image_style_prompt）==========
UPDATE sys_ai_image_style_prompt
SET content = TRIM(TRAILING '。' FROM TRIM(REGEXP_REPLACE(
        content,
        '[。；;]?(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}',
        '')))
WHERE content REGEXP '(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}';

-- ========== 2. 全局默认提示词（sys_ai_prompt，capability=image）==========
-- content 与 default_content 同步清理，避免管理端「恢复默认」把占位符带回；variables 列表同步去掉 style,notes。
UPDATE sys_ai_prompt
SET content = TRIM(TRAILING '。' FROM TRIM(REGEXP_REPLACE(
        content,
        '\\n?(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}',
        ''))),
    default_content = TRIM(TRAILING '。' FROM TRIM(REGEXP_REPLACE(
        default_content,
        '\\n?(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}',
        ''))),
    variables = TRIM(TRIM(TRAILING ',' FROM REPLACE(REPLACE(COALESCE(variables, ''), ',style,notes,', ','), ',style,notes', '')))
WHERE capability = 'image'
  AND (content REGEXP '(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}'
       OR default_content REGEXP '(整体画风|画风|补充要求|补充说明)：\\{\\{(style|notes)\\}\\}');

-- ========== 3. 补齐缺失的人物负向词（按画风名，未列出的新画风仍走全局回落）==========
INSERT INTO sys_ai_image_style_prompt (style_id, prompt_key, content)
SELECT s.style_id, 'ai.image.character_negative', v.content
FROM sys_ai_image_style s
JOIN (
    SELECT '2D动漫' AS style_name,
           '真人照片, 厚涂油画, 三维写实渲染, 水墨国风, 低多边形, 粗糙建模, 低分辨率, 画面脏乱, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶' AS content
    UNION ALL
    SELECT '古风',
           '真人照片, 日式动漫大眼, 三维渲染, 浓烈油画笔触, 霓虹高饱和, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'
) v ON v.style_name = s.style_name
WHERE NOT EXISTS (
    SELECT 1 FROM sys_ai_image_style_prompt p
    WHERE p.style_id = s.style_id AND p.prompt_key = 'ai.image.character_negative'
);
