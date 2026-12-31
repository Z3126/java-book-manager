-- V4 审计整改：大小写唯一用户名、书架可索引前缀检索列、乐观锁版本、限流清理索引、笔记列表索引。
-- 只新增列/索引；已有数据保持不变，回填后再收紧 NOT NULL。

-- 1) 用户名大小写不敏感唯一（数据库唯一约束兜底，应用写 username_lower）。
ALTER TABLE users ADD COLUMN username_lower VARCHAR(20) NULL;
UPDATE users SET username_lower = LOWER(username);
ALTER TABLE users MODIFY COLUMN username_lower VARCHAR(20) NOT NULL;
CREATE UNIQUE INDEX uk_users_username_lower ON users (username_lower);

-- 2) 书架：小写检索列供 B-tree 前缀范围扫描（q 参数），版本列供 If-Match 乐观锁。
ALTER TABLE reader_books ADD COLUMN title_lower VARCHAR(60) NULL;
ALTER TABLE reader_books ADD COLUMN author_lower VARCHAR(40) NULL;
ALTER TABLE reader_books ADD COLUMN version INT NOT NULL DEFAULT 0;
UPDATE reader_books SET title_lower = LOWER(title), author_lower = LOWER(author);
ALTER TABLE reader_books MODIFY COLUMN title_lower VARCHAR(60) NOT NULL;
ALTER TABLE reader_books MODIFY COLUMN author_lower VARCHAR(40) NOT NULL;
CREATE INDEX idx_reader_books_user_title_lower ON reader_books (user_id, title_lower);
CREATE INDEX idx_reader_books_user_author_lower ON reader_books (user_id, author_lower);

-- 3) 登录失败记录按窗口起始时间清理；4) 笔记按用户+电子书过滤、按创建时间倒序。
CREATE INDEX idx_login_attempts_window_started ON login_attempts (window_started_at);
CREATE INDEX idx_reader_notes_user_created ON reader_notes (user_id, created_at, id);
CREATE INDEX idx_reader_notes_user_ebook_created ON reader_notes (user_id, ebook_id, created_at, id);

-- 5) 与账号无关的注册/登录 IP 固定窗口限流（多实例共享）。
CREATE TABLE auth_rate_limits (
    scope VARCHAR(32) NOT NULL,
    subject_key VARCHAR(64) NOT NULL,
    attempt_count INT NOT NULL,
    window_started_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    PRIMARY KEY (scope, subject_key)
);
CREATE INDEX idx_auth_rate_limits_expires_at ON auth_rate_limits (expires_at);
