-- V1 基线：与旧版 schema.sql 完全一致的六张表（由 Flyway 唯一管理，应用不再自动执行 schema.sql）。
-- 仅使用 MySQL / MariaDB 与 H2（MODE=MySQL）都支持的标准语法，字符集取数据库默认值。
-- 旧库（已有这些表但没有 flyway_schema_history）由 spring.flyway.baseline-on-migrate=true
-- 以 baseline-version=1 建立基线，标记 V1 已应用，随后只执行 V2 及更高版本，不重建、不清空数据。

CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(20) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(30) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_username UNIQUE (username)
);

CREATE TABLE IF NOT EXISTS auth_tokens (
    token_hash CHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (token_hash),
    CONSTRAINT fk_auth_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

-- 个人书架（与前端契约同名字段），按用户隔离。
CREATE TABLE IF NOT EXISTS reader_books (
    id VARCHAR(36) NOT NULL,
    user_id BIGINT NOT NULL,
    title VARCHAR(60) NOT NULL,
    author VARCHAR(40) NOT NULL,
    category VARCHAR(30) NOT NULL,
    status VARCHAR(16) NOT NULL,
    rating INT NULL,
    palette VARCHAR(16) NOT NULL,
    note VARCHAR(120) NOT NULL,
    added_at BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_reader_books_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

-- 图书馆藏（独立于个人书架），字段保持与原控制台项目一致。
CREATE TABLE IF NOT EXISTS books (
    id BIGINT NOT NULL AUTO_INCREMENT,
    title VARCHAR(100) NOT NULL,
    author VARCHAR(60) NOT NULL,
    category VARCHAR(30) NOT NULL,
    isbn VARCHAR(13) NULL,
    price DECIMAL(8,2) NOT NULL,
    stock INT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_books_isbn UNIQUE (isbn)
);

-- 阅读进度：每个用户每本电子书一行。
CREATE TABLE IF NOT EXISTS reading_progress (
    user_id BIGINT NOT NULL,
    ebook_id VARCHAR(64) NOT NULL,
    location VARCHAR(255) NOT NULL,
    percentage DECIMAL(5,2) NOT NULL,
    updated_at BIGINT NOT NULL,
    PRIMARY KEY (user_id, ebook_id),
    CONSTRAINT fk_reading_progress_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

-- 阅读笔记与摘录：保存 EPUB CFI 位置（location）。
CREATE TABLE IF NOT EXISTS reader_notes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    ebook_id VARCHAR(64) NOT NULL,
    excerpt VARCHAR(1000) NOT NULL,
    comment VARCHAR(500) NOT NULL,
    location VARCHAR(255) NOT NULL,
    percentage DECIMAL(5,2) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_reader_notes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);
