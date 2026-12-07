-- E 模块：预置生图画风提示词组
-- 对齐图库风格口径（2d / 3d_anime / photorealistic / semi_realistic），另加国风水墨、厚涂插画两组。
-- 每组 6 个 key 全覆盖；画风词写死在模板里（不带 {{style}}，避免与作品题材画风冲突），
-- 人物/道具正文 key 保留 viewCaption / name / meta / appearance / desc / state / direction / notes 占位符。
-- 幂等：画风重名不覆盖，提示词已存在不覆盖（保留管理端后续手改）。

-- ========== 3D动漫 ==========
INSERT INTO sys_ai_image_style (style_name, status, sort, remark, create_by, create_time)
SELECT '3D动漫', '0', 2, '预置画风：皮克斯/日式三维渲染，圆润建模与影棚光', 'admin', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_ai_image_style WHERE style_name = '3D动漫');
SET @s_3d = (SELECT style_id FROM sys_ai_image_style WHERE style_name = '3D动漫');
INSERT IGNORE INTO sys_ai_image_style_prompt (style_id, prompt_key, content) VALUES
(@s_3d, 'ai.image.character_front', '三维动画角色设定图（3D animated character sheet）：竖幅全身立绘，画面中必须有且仅有该角色从头到脚的完整身体——{{viewCaption}}。角色：{{name}}{{meta}}。外观设定：{{appearance}}。视角要求：{{direction}}；双臂自然下垂，自然站立。画风：高品质三维动画渲染，皮克斯风格角色造型，圆润干净的建模轮廓，平滑材质，柔和影棚布光，皮肤与衣物有细腻次表面散射质感。构图：竖幅全身像，头顶与脚下留空白边距，严禁裁切身体。画面：纯白无缝背景，均匀打光。补充要求：{{notes}}'),
(@s_3d, 'ai.image.character_ref', '三维动画角色设定图（3D animated character sheet）——{{viewCaption}}。与参考图必须是完全同一个人：脸型五官、发型发色、服装款式配色、体型比例严格一致，只换视角，不得换装改发型。画风：高品质三维动画渲染，皮克斯风格造型，圆润建模轮廓，柔和影棚布光与次表面散射质感。竖幅全身像，头顶脚下留边距，严禁裁切。纯白背景。角色：{{name}}{{meta}}。视角要求：{{direction}}'),
(@s_3d, 'ai.image.character_negative', '真人照片, 二维平涂, 描线漫画, 低多边形, 粗糙建模, 塑料感皮肤, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'),
(@s_3d, 'ai.image.item_front', '三维动画道具设定图（3D prop sheet）：画面中只有这一个道具的这一个角度——{{viewCaption}}。道具：{{name}}。外观描述：{{desc}}。剧情状态：{{state}}。视角要求：{{direction}}。画风：与三维动画电影一致的高质量渲染道具，造型概括干净，材质质感清晰，柔和影棚布光。完整轮廓入画留边距，纯色中性背景'),
(@s_3d, 'ai.image.item_ref', '三维动画道具设定图——{{viewCaption}}。与参考图是完全同一个道具：尺寸比例、材质、颜色、磨损严格一致，只换角度。画风：三维动画电影级渲染，干净造型与柔和影棚光。完整轮廓入画，纯色中性背景。道具：{{name}}。视角要求：{{direction}}'),
(@s_3d, 'ai.image.item_negative', '照片实拍, 二维平涂, 低分辨率, 变形, 多道具, 文字水印, 复杂背景, 低多边形, 粗糙建模');

-- ========== 写实 ==========
INSERT INTO sys_ai_image_style (style_name, status, sort, remark, create_by, create_time)
SELECT '写实', '0', 3, '预置画风：真人定妆照质感，物理光影与细节纹理', 'admin', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_ai_image_style WHERE style_name = '写实');
SET @s_real = (SELECT style_id FROM sys_ai_image_style WHERE style_name = '写实');
INSERT IGNORE INTO sys_ai_image_style_prompt (style_id, prompt_key, content) VALUES
(@s_real, 'ai.image.character_front', '真人角色定妆照（character reference photo）：竖幅全身立姿，画面中必须有且仅有该角色从头到脚的完整身体——{{viewCaption}}。角色：{{name}}{{meta}}。外观设定：{{appearance}}。视角要求：{{direction}}；双臂自然下垂，自然站姿。画风：写实摄影质感，真人电影定妆照，皮肤毛孔与织物纹理清晰，发丝细节真实，物理准确的光影与材质反射。构图：竖幅全身像，头顶与脚下留空白边距，严禁裁切身体。画面：纯白无缝影棚背景，均匀专业布光。补充要求：{{notes}}'),
(@s_real, 'ai.image.character_ref', '真人角色定妆照——{{viewCaption}}。与参考图必须是完全同一个人：五官长相、发型发色、服装款式配色、身材比例严格一致，只换视角，不得换装改发型。画风：写实摄影质感，真人电影定妆照，皮肤与织物细节真实，物理准确光影。竖幅全身像，头顶脚下留边距，严禁裁切。纯白影棚背景。角色：{{name}}{{meta}}。视角要求：{{direction}}'),
(@s_real, 'ai.image.character_negative', '动漫风格, 卡通, 插画, 油画, 3D渲染感, 塑料皮肤, 过度磨皮, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'),
(@s_real, 'ai.image.item_front', '实物道具定妆照（prop reference photo）：画面中只有这一个道具的这一个角度——{{viewCaption}}。道具：{{name}}。外观描述：{{desc}}。剧情状态：{{state}}。视角要求：{{direction}}。画风：写实产品摄影，材质纹理与使用痕迹真实，物理准确的光影反射。完整轮廓入画留边距，纯色中性影棚背景'),
(@s_real, 'ai.image.item_ref', '实物道具定妆照——{{viewCaption}}。与参考图是完全同一个道具：尺寸比例、材质、颜色、磨损严格一致，只换角度。画风：写实产品摄影质感，物理准确光影。完整轮廓入画，纯色中性影棚背景。道具：{{name}}。视角要求：{{direction}}'),
(@s_real, 'ai.image.item_negative', '动漫风格, 插画, 油画, 手绘感, 低分辨率, 变形, 多道具, 文字水印, 复杂背景, 过度修图');

-- ========== 半写实 ==========
INSERT INTO sys_ai_image_style (style_name, status, sort, remark, create_by, create_time)
SELECT '半写实', '0', 4, '预置画风：写实光影加绘画笔触，游戏原画质感', 'admin', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_ai_image_style WHERE style_name = '半写实');
SET @s_semi = (SELECT style_id FROM sys_ai_image_style WHERE style_name = '半写实');
INSERT IGNORE INTO sys_ai_image_style_prompt (style_id, prompt_key, content) VALUES
(@s_semi, 'ai.image.character_front', '半写实角色设定图（semi-realistic character sheet）：竖幅全身立绘，画面中必须有且仅有该角色从头到脚的完整身体——{{viewCaption}}。角色：{{name}}{{meta}}。外观设定：{{appearance}}。视角要求：{{direction}}；双臂自然下垂，自然站立。画风：半写实数字绘画，写实光影与人体结构基础上保留可见笔触，面部五官精致概括，材质刻画真实但不过度照片化，游戏角色原画质感。构图：竖幅全身像，头顶与脚下留空白边距，严禁裁切身体。画面：纯白无缝背景，均匀打光。补充要求：{{notes}}'),
(@s_semi, 'ai.image.character_ref', '半写实角色设定图——{{viewCaption}}。与参考图必须是完全同一个人：脸型五官、发型发色、服装款式配色、体型比例严格一致，只换视角，不得换装改发型。画风：半写实数字绘画，写实光影加可见笔触，游戏原画质感。竖幅全身像，头顶脚下留边距，严禁裁切。纯白背景。角色：{{name}}{{meta}}。视角要求：{{direction}}'),
(@s_semi, 'ai.image.character_negative', '真人照片, 纯二维平涂, 日式萌系大头, 低分辨率, 变形, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'),
(@s_semi, 'ai.image.item_front', '半写实道具设定图——{{viewCaption}}。画面中只有这一个道具的这一个角度。道具：{{name}}。外观描述：{{desc}}。剧情状态：{{state}}。视角要求：{{direction}}。画风：半写实数字绘画，写实结构加绘画笔触，材质清晰概括。完整轮廓入画留边距，纯色中性背景'),
(@s_semi, 'ai.image.item_ref', '半写实道具设定图——{{viewCaption}}。与参考图是完全同一个道具：尺寸比例、材质、颜色、磨损严格一致，只换角度。画风：半写实数字绘画，笔触质感统一。完整轮廓入画，纯色中性背景。道具：{{name}}。视角要求：{{direction}}'),
(@s_semi, 'ai.image.item_negative', '真人照片, 平涂卡通, 低分辨率, 变形, 多道具, 文字水印, 复杂背景');

-- ========== 国风水墨 ==========
INSERT INTO sys_ai_image_style (style_name, status, sort, remark, create_by, create_time)
SELECT '国风水墨', '0', 5, '预置画风：工笔白描加水墨设色，古装仙侠题材', 'admin', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_ai_image_style WHERE style_name = '国风水墨');
SET @s_ink = (SELECT style_id FROM sys_ai_image_style WHERE style_name = '国风水墨');
INSERT IGNORE INTO sys_ai_image_style_prompt (style_id, prompt_key, content) VALUES
(@s_ink, 'ai.image.character_front', '国风角色设定图（Chinese ink-style character sheet）：竖幅全身立绘，画面中必须有且仅有该角色从头到脚的完整身体——{{viewCaption}}。角色：{{name}}{{meta}}。外观设定：{{appearance}}。视角要求：{{direction}}；双臂自然下垂，自然站立。画风：国风水墨设色，工笔白描勾勒衣纹与轮廓，淡彩晕染层层过渡，衣袂飘逸，古典审美，发饰与衣料纹样细腻。构图：竖幅全身像，头顶与脚下留空白边距，严禁裁切身体。画面：纯白无缝背景，均匀打光。补充要求：{{notes}}'),
(@s_ink, 'ai.image.character_ref', '国风角色设定图——{{viewCaption}}。与参考图必须是完全同一个人：脸型五官、发型发饰、服装款式配色、体型比例严格一致，只换视角，不得换装改发型。画风：国风水墨设色，工笔白描加淡彩晕染，衣袂飘逸。竖幅全身像，头顶脚下留边距，严禁裁切。纯白背景。角色：{{name}}{{meta}}。视角要求：{{direction}}'),
(@s_ink, 'ai.image.character_negative', '照片写实, 日式动漫大眼, 三维渲染, 浓烈油画笔触, 霓虹高饱和, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'),
(@s_ink, 'ai.image.item_front', '国风道具设定图——{{viewCaption}}。画面中只有这一个道具的这一个角度。道具：{{name}}。外观描述：{{desc}}。剧情状态：{{state}}。视角要求：{{direction}}。画风：水墨淡彩加精细白描，古典器物审美，纹样刻画细腻。完整轮廓入画留边距，纯色中性背景'),
(@s_ink, 'ai.image.item_ref', '国风道具设定图——{{viewCaption}}。与参考图是完全同一个道具：尺寸比例、材质、颜色、磨损严格一致，只换角度。画风：水墨淡彩白描，古典质感统一。完整轮廓入画，纯色中性背景。道具：{{name}}。视角要求：{{direction}}'),
(@s_ink, 'ai.image.item_negative', '照片写实, 日式动漫, 三维渲染, 低分辨率, 变形, 多道具, 文字水印, 复杂背景');

-- ========== 厚涂插画 ==========
INSERT INTO sys_ai_image_style (style_name, status, sort, remark, create_by, create_time)
SELECT '厚涂插画', '0', 6, '预置画风：影视概念厚涂，块面光影与强体积感', 'admin', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_ai_image_style WHERE style_name = '厚涂插画');
SET @s_imp = (SELECT style_id FROM sys_ai_image_style WHERE style_name = '厚涂插画');
INSERT IGNORE INTO sys_ai_image_style_prompt (style_id, prompt_key, content) VALUES
(@s_imp, 'ai.image.character_front', '厚涂角色设定图（painterly character concept art）：竖幅全身立绘，画面中必须有且仅有该角色从头到脚的完整身体——{{viewCaption}}。角色：{{name}}{{meta}}。外观设定：{{appearance}}。视角要求：{{direction}}；双臂自然下垂，自然站立。画风：影视概念设定厚涂，块面化光影塑造强体积感，边缘清晰，材质层次丰富，色彩关系明确，主光源方向统一。构图：竖幅全身像，头顶与脚下留空白边距，严禁裁切身体。画面：纯白无缝背景，均匀打光。补充要求：{{notes}}'),
(@s_imp, 'ai.image.character_ref', '厚涂角色设定图——{{viewCaption}}。与参考图必须是完全同一个人：脸型五官、发型发色、服装款式配色、体型比例严格一致，只换视角，不得换装改发型。画风：影视概念厚涂，块面光影强体积感，笔触硬朗。竖幅全身像，头顶脚下留边距，严禁裁切。纯白背景。角色：{{name}}{{meta}}。视角要求：{{direction}}'),
(@s_imp, 'ai.image.character_negative', '真人照片, 平涂动漫, 水彩晕染, 低分辨率, 画面脏乱, 多角色, 多视角拼图, 文字, 标注, 水印, 有色背景, 半身像, 特写, 身体被画面边缘裁切, 缺少脚部, 缺少头顶'),
(@s_imp, 'ai.image.item_front', '厚涂道具设定图——{{viewCaption}}。画面中只有这一个道具的这一个角度。道具：{{name}}。外观描述：{{desc}}。剧情状态：{{state}}。视角要求：{{direction}}。画风：影视概念厚涂，块面光影塑造体积，材质渲染层次丰富。完整轮廓入画留边距，纯色中性背景'),
(@s_imp, 'ai.image.item_ref', '厚涂道具设定图——{{viewCaption}}。与参考图是完全同一个道具：尺寸比例、材质、颜色、磨损严格一致，只换角度。画风：影视概念厚涂，光影块面统一。完整轮廓入画，纯色中性背景。道具：{{name}}。视角要求：{{direction}}'),
(@s_imp, 'ai.image.item_negative', '真人照片, 平涂卡通, 水彩晕染, 低分辨率, 变形, 多道具, 文字水印, 复杂背景');
