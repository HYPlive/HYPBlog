-- 仅存一条全站默认配置。重复执行不会覆盖管理员保存的选择。
CREATE TABLE IF NOT EXISTS blog_publish_defaults (
    id TINYINT UNSIGNED NOT NULL PRIMARY KEY,
    appreciation BOOLEAN NOT NULL DEFAULT FALSE,
    recommend BOOLEAN NOT NULL DEFAULT FALSE,
    comment_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    is_top BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT chk_blog_publish_defaults_singleton CHECK (id = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO blog_publish_defaults (id) VALUES (1) ON DUPLICATE KEY UPDATE id=1;
