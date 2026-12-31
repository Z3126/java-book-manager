-- V2 业务迁移：账号角色（reader/admin）、登录失败限流表、分页/限流/清理所需索引。
-- 老库执行本迁移时，已有用户的 role 取默认值 'reader'，数据保持不变。

ALTER TABLE users ADD COLUMN role VARCHAR(16) NOT NULL DEFAULT 'reader';
ALTER TABLE users ADD CONSTRAINT chk_users_role CHECK (role IN ('reader', 'admin'));

-- 登录失败计数：按（小写用户名, 客户端 IP）维度做 15 分钟固定窗口，最多 5 次失败。
CREATE TABLE login_attempts (
    username_lower VARCHAR(20) NOT NULL,
    client_ip VARCHAR(45) NOT NULL,
    failed_count INT NOT NULL,
    window_started_at BIGINT NOT NULL,
    locked_until BIGINT NULL,
    PRIMARY KEY (username_lower, client_ip)
);
CREATE INDEX idx_login_attempts_locked_until ON login_attempts (locked_until);

-- 个人书架：按用户分页/最近排序、状态筛选、标题排序键。
CREATE INDEX idx_reader_books_user_added ON reader_books (user_id, added_at, id);
CREATE INDEX idx_reader_books_user_status ON reader_books (user_id, status);

-- 令牌：按用户逐出最旧、按过期时间清理。
CREATE INDEX idx_auth_tokens_user_created ON auth_tokens (user_id, created_at);
CREATE INDEX idx_auth_tokens_expires_at ON auth_tokens (expires_at);

-- 馆藏标题/作者前缀检索。
CREATE INDEX idx_books_title ON books (title);
CREATE INDEX idx_books_author ON books (author);
