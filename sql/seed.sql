-- 示例数据：仅用于功能演示，可在正式使用前删除。
-- 需先执行 sql/schema.sql。请使用支持 utf8mb4 / utf8mb3 字符集的客户端导入，避免中文乱码。

USE library_db;

INSERT IGNORE INTO books (title, author, category, isbn, price, stock) VALUES
('三体', '刘慈欣', '科幻', '9787536692930', 23.00, 12),
('活着', '余华', '文学', '9787506365437', 39.50, 6),
('Java 核心技术 卷I', 'Cay S. Horstmann', '计算机', '9787111636663', 149.00, 5),
('数据库系统概论', '王珊、萨师煊', '教材', '9787040406641', 59.00, 8);
