package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.dto.BookDtos.BookCreateRequest;
import com.github.z3126.library.dto.BookDtos.BookUpdateRequest;
import com.github.z3126.library.dto.BookDtos.BookView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 个人书架：严格按用户隔离，所有查询都带 user_id 条件。
 * 他人条目与不存在的条目统一返回 404，不泄露其是否存在。
 */
@Service
public class ShelfService {

    public static final List<String> CATEGORIES = List.of("文学", "小说", "历史", "心理", "社科", "计算机", "设计", "其他");
    public static final List<String> STATUSES = List.of("want", "reading", "read");
    public static final List<String> PALETTES = List.of("forest", "tomato", "mustard", "blue", "plum", "sky");

    private static final Set<String> CATEGORY_SET = Set.copyOf(CATEGORIES);
    private static final Set<String> STATUS_SET = Set.copyOf(STATUSES);
    private static final Set<String> PALETTE_SET = Set.copyOf(PALETTES);

    private final JdbcTemplate jdbcTemplate;

    public ShelfService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<BookView> list(long userId, String query, String status, String sort) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalizedStatus = status == null ? "" : status.trim();
        if (!normalizedStatus.isEmpty() && !STATUS_SET.contains(normalizedStatus)) {
            errors.put("status", "状态筛选只能为 want、reading 或 read");
        }
        String normalizedSort = sort == null || sort.isBlank() ? "recent" : sort.trim();
        if (!Set.of("recent", "title", "rating").contains(normalizedSort)) {
            errors.put("sort", "排序方式只能为 recent、title 或 rating");
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        StringBuilder sql = new StringBuilder(
                "SELECT id, title, author, category, status, rating, palette, note, added_at FROM reader_books WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);
        if (!normalizedStatus.isEmpty()) {
            sql.append(" AND status = ?");
            params.add(normalizedStatus);
        }
        if (query != null && !query.isBlank()) {
            // 关键词按空白分词，多个词之间是 AND；每个词需命中书名/作者/分类/笔记之一。
            for (String token : query.trim().split("\\s+")) {
                String pattern = "%" + escapeLike(token.toLowerCase(Locale.ROOT)) + "%";
                sql.append(" AND (LOWER(title) LIKE ? ESCAPE '!' OR LOWER(author) LIKE ? ESCAPE '!'"
                        + " OR LOWER(category) LIKE ? ESCAPE '!' OR LOWER(note) LIKE ? ESCAPE '!')");
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
            }
        }
        sql.append(" ORDER BY added_at DESC, id DESC");
        List<BookView> books = new ArrayList<>(jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapBook(rs), params.toArray()));

        if ("title".equals(normalizedSort)) {
            // 中文书名按拼音排序（JDK 自带 zh_CN Collator），避免按 Unicode 码点得到无意义顺序。
            Collator collator = Collator.getInstance(Locale.CHINA);
            books.sort((a, b) -> {
                int byTitle = collator.compare(a.title(), b.title());
                if (byTitle != 0) {
                    return byTitle;
                }
                int byAdded = Long.compare(b.addedAt(), a.addedAt());
                return byAdded != 0 ? byAdded : b.id().compareTo(a.id());
            });
        } else if ("rating".equals(normalizedSort)) {
            // 评分降序，未评分排最后；同分按加入时间倒序。
            books.sort((a, b) -> {
                if (a.rating() == null && b.rating() != null) {
                    return 1;
                }
                if (a.rating() != null && b.rating() == null) {
                    return -1;
                }
                if (a.rating() != null) {
                    int byRating = Integer.compare(b.rating(), a.rating());
                    if (byRating != 0) {
                        return byRating;
                    }
                }
                int byAdded = Long.compare(b.addedAt(), a.addedAt());
                return byAdded != 0 ? byAdded : b.id().compareTo(a.id());
            });
        }
        return books;
    }

    public BookView create(long userId, BookCreateRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        String title = requiredText(errors, "title", "书名", request.title(), 60);
        String author = requiredText(errors, "author", "作者", request.author(), 40);
        String category = requiredText(errors, "category", "分类", request.category(), 30);
        if (category != null && !CATEGORY_SET.contains(category)) {
            errors.put("category", "分类只能为以下之一：" + String.join("、", CATEGORIES));
        }
        String status = requiredText(errors, "status", "状态", request.status(), 16);
        if (status != null && !STATUS_SET.contains(status)) {
            errors.put("status", "状态只能为 want、reading 或 read");
        }
        String palette = requiredText(errors, "palette", "配色", request.palette(), 16);
        if (palette != null && !PALETTE_SET.contains(palette)) {
            errors.put("palette", "配色只能为 forest、tomato、mustard、blue、plum 或 sky");
        }
        String note = request.note() == null ? "" : request.note().trim();
        if (note.length() > 120) {
            errors.put("note", "笔记不能超过 120 个字符");
        }
        Integer rating = request.rating();
        if (rating != null && (rating < 1 || rating > 5)) {
            errors.put("rating", "评分需为 1–5 的整数");
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        // 评分只对已读书籍有意义：非 read 状态一律存 null。
        Integer effectiveRating = "read".equals(status) ? rating : null;
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        jdbcTemplate.update(
                "INSERT INTO reader_books (id, user_id, title, author, category, status, rating, palette, note, added_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, userId, title, author, category, status, effectiveRating, palette, note, now);
        return new BookView(id, title, author, category, status, effectiveRating, palette, note, now);
    }

    /**
     * 部分更新：只修改请求体里出现的字段；addedAt 永不改变。
     * 书籍改为非 read 状态时评分自动清空；rating 显式传 null 也会清空评分。
     */
    public BookView update(long userId, String id, BookUpdateRequest request) {
        BookView existing = findOwned(userId, id);
        Map<String, String> errors = new LinkedHashMap<>();

        String title = existing.title();
        if (request.has("title")) {
            String value = request.text("title");
            if (value == null || value.isBlank()) {
                errors.put("title", "书名不能为空");
            } else if (value.trim().length() > 60) {
                errors.put("title", "书名不能超过 60 个字符");
            } else {
                title = value.trim();
            }
        }
        String author = existing.author();
        if (request.has("author")) {
            String value = request.text("author");
            if (value == null || value.isBlank()) {
                errors.put("author", "作者不能为空");
            } else if (value.trim().length() > 40) {
                errors.put("author", "作者不能超过 40 个字符");
            } else {
                author = value.trim();
            }
        }
        String category = existing.category();
        if (request.has("category")) {
            String value = request.text("category");
            if (value == null || value.isBlank()) {
                errors.put("category", "分类不能为空");
            } else if (!CATEGORY_SET.contains(value.trim())) {
                errors.put("category", "分类只能为以下之一：" + String.join("、", CATEGORIES));
            } else {
                category = value.trim();
            }
        }
        String status = existing.status();
        if (request.has("status")) {
            String value = request.text("status");
            if (value == null || value.isBlank()) {
                errors.put("status", "状态不能为空");
            } else if (!STATUS_SET.contains(value.trim())) {
                errors.put("status", "状态只能为 want、reading 或 read");
            } else {
                status = value.trim();
            }
        }
        String palette = existing.palette();
        if (request.has("palette")) {
            String value = request.text("palette");
            if (value == null || value.isBlank()) {
                errors.put("palette", "配色不能为空");
            } else if (!PALETTE_SET.contains(value.trim())) {
                errors.put("palette", "配色只能为 forest、tomato、mustard、blue、plum 或 sky");
            } else {
                palette = value.trim();
            }
        }
        String note = existing.note();
        if (request.has("note")) {
            String value = request.text("note");
            note = value == null ? "" : value.trim();
            if (note.length() > 120) {
                errors.put("note", "笔记不能超过 120 个字符");
            }
        }
        Integer rating = existing.rating();
        if (request.has("rating")) {
            Integer value = request.rating();
            if (value != null && (value < 1 || value > 5)) {
                errors.put("rating", "评分需为 1–5 的整数");
            } else {
                rating = value;
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        Integer effectiveRating = "read".equals(status) ? rating : null;
        int changed = jdbcTemplate.update(
                "UPDATE reader_books SET title = ?, author = ?, category = ?, status = ?, rating = ?, palette = ?, note = ? "
                        + "WHERE id = ? AND user_id = ?",
                title, author, category, status, effectiveRating, palette, note, id, userId);
        if (changed == 0) {
            throw ApiException.notFound("图书不存在");
        }
        return new BookView(id, title, author, category, status, effectiveRating, palette, note, existing.addedAt());
    }

    public void delete(long userId, String id) {
        int changed = jdbcTemplate.update("DELETE FROM reader_books WHERE id = ? AND user_id = ?", id, userId);
        if (changed == 0) {
            throw ApiException.notFound("图书不存在");
        }
    }

    private BookView findOwned(long userId, String id) {
        List<BookView> found = jdbcTemplate.query(
                "SELECT id, title, author, category, status, rating, palette, note, added_at FROM reader_books "
                        + "WHERE id = ? AND user_id = ?",
                (rs, rowNum) -> mapBook(rs), id, userId);
        if (found.isEmpty()) {
            throw ApiException.notFound("图书不存在");
        }
        return found.get(0);
    }

    private static BookView mapBook(ResultSet rs) throws SQLException {
        int ratingValue = rs.getInt("rating");
        Integer rating = rs.wasNull() ? null : ratingValue;
        return new BookView(
                rs.getString("id"),
                rs.getString("title"),
                rs.getString("author"),
                rs.getString("category"),
                rs.getString("status"),
                rating,
                rs.getString("palette"),
                rs.getString("note"),
                rs.getLong("added_at"));
    }

    private static String requiredText(Map<String, String> errors, String field, String label, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            errors.put(field, label + "不能为空");
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            errors.put(field, label + "不能超过 " + maxLength + " 个字符");
            return null;
        }
        return trimmed;
    }

    /** 把 LIKE 模式中的通配符按字面量处理（配合 SQL 中的 ESCAPE '!'）。 */
    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
