-- E 模块：导演（skill）用户级定制
-- 公司上传的 skill 仍保存在 sys_ai_skill，作为只读基线；用户改过的文件按 user_id 另存到 sys_ai_skill_user_file。
-- 读取时以用户覆盖内容替换基线同路径文件，其余文件继续取基线；删除覆盖记录即还原公司当前最新版。
-- 状态：开发库 script_platform_dev 已执行；生产库 p06_platform 待迁移执行。

CREATE TABLE IF NOT EXISTS sys_ai_skill_user (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT       NOT NULL COMMENT '用户ID',
    skill_id    BIGINT       NOT NULL COMMENT '基线 skill ID（sys_ai_skill.id）',
    base_hash   VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '首次定制时基线内容 SHA-256，用于比对原版是否更新',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME     DEFAULT NULL COMMENT '最后修改时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_skill_user (user_id, skill_id),
    KEY idx_ai_skill_user_skill (skill_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'AI skill 用户级定制元信息';

CREATE TABLE IF NOT EXISTS sys_ai_skill_user_file (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT       NOT NULL COMMENT '用户ID',
    skill_id    BIGINT       NOT NULL COMMENT '基线 skill ID（sys_ai_skill.id）',
    file_path   VARCHAR(255) NOT NULL COMMENT '相对路径，与基线 file_tree 的 @@@FILE: 路径一致',
    content     MEDIUMTEXT   NOT NULL COMMENT '用户保存的文件全文',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME     DEFAULT NULL COMMENT '最后修改时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_skill_user_file (user_id, skill_id, file_path),
    KEY idx_ai_skill_user_file_skill (skill_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'AI skill 用户级单文件覆盖内容';