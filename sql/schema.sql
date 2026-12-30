-- 图书信息管理系统：数据库与表结构
-- 在 MySQL 客户端中执行：SOURCE sql/schema.sql;  （或使用图形工具导入）

CREATE DATABASE IF NOT EXISTS library_db
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE library_db;

CREATE TABLE IF NOT EXISTS books (
    id INT NOT NULL AUTO_INCREMENT COMMENT '图书编号，自动增长',
    title VARCHAR(100) NOT NULL COMMENT '书名',
    author VARCHAR(60) NOT NULL COMMENT '作者',
    category VARCHAR(30) NOT NULL DEFAULT '其他' COMMENT '分类',
    isbn VARCHAR(20) NULL COMMENT 'ISBN（去除连字符和空格后保存）',
    price DECIMAL(8, 2) NOT NULL DEFAULT 0.00 COMMENT '价格（元）',
    stock INT NOT NULL DEFAULT 0 COMMENT '库存数量',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '录入时间',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后修改时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_books_isbn (isbn),
    KEY idx_books_title (title),
    KEY idx_books_category (category),
    CONSTRAINT chk_books_price CHECK (price >= 0),
    CONSTRAINT chk_books_stock CHECK (stock >= 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci
  COMMENT = '图书信息表';
