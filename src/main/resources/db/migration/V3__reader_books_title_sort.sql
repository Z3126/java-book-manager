-- V3 业务迁移：个人书架标题排序键（小写拼音）。
-- 新写入的条目由应用计算 title_sort；历史条目的 title_sort 为 NULL，
-- 应用启动时由 TitleSortBackfill 回填（Flyway SQL 迁移无法计算拼音）。
-- 该列只用于 ORDER BY，不进入任何 REST 响应，保持旧字段契约不变。

ALTER TABLE reader_books ADD COLUMN title_sort VARCHAR(120) NULL;
CREATE INDEX idx_reader_books_user_titlesort ON reader_books (user_id, title_sort, added_at, id);
