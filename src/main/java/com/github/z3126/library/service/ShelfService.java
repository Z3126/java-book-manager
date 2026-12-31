package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.dto.BookDtos.BookCreateRequest;
import com.github.z3126.library.dto.BookDtos.BookPage;
import com.github.z3126.library.dto.BookDtos.BookUpdateRequest;
import com.github.z3126.library.dto.BookDtos.BookView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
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
    private static final Set<String> SORT_SET = Set.of("recent", "title", "rating");
    /** 分页模式默认每页条数与上限。 */
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    /** 搜索关键词最大长度（前缀匹配，过长直接 400 而不是静默截断）。 */
    private static final int MAX_SEARCH_LENGTH = 40;
    private static final String COLUMNS = "id, title, author, category, status, rating, palette, note, added_at, version";

    private final JdbcTemplate jdbcTemplate;
    private final int maxBooksPerUser;
    private final int maxQueryLength;
    private final int maxQueryTokens;

    public ShelfService(JdbcTemplate jdbcTemplate,
                        @Value("${app.quota.max-books:1000}") int maxBooksPerUser,
                        @Value("${app.search.query-max-length:40}") int maxQueryLength,
                        @Value("${app.search.query-max-tokens:8}") int maxQueryTokens) {
        if (maxBooksPerUser <= 0 || maxQueryLength <= 0 || maxQueryTokens <= 0) {
            throw new IllegalArgumentException("配额与搜索上限必须为正数");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.maxBooksPerUser = maxBooksPerUser;
        this.maxQueryLength = maxQueryLength;
        this.maxQueryTokens = maxQueryTokens;
    }

    public int maxBooksPerUser() {
        return maxBooksPerUser;
    }

    /**
     * 兼容旧接口：无 page/size 参数时返回完整数组。
     * 排序已全部下推到 SQL（title 使用拼音排序键 title_sort），不再在内存中用 Collator 全量排序。
     */
    public List<BookView> list(long userId, String query, String status, String sort) {
        Filter filter = validate(status, sort, query);
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM reader_books WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);
        filter.applyLegacy(sql, params);
        sql.append(orderBy(filter.sort()));
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapBook(rs), params.toArray());
    }

    /**
     * 分页查询：总数与当前页数据均来自真实 SQL（COUNT(*) 与 LIMIT/OFFSET），搜索/筛选/排序全部下推。
     * page 从 1 开始；size 缺省 20、上限 100；越界或非数字返回 400（fields.page / fields.size）。
     * q 为前缀搜索（标题、作者或拼音排序键以 q 开头，配合 B-tree 索引可走范围扫描）；
     * 若未传 q 而传了旧参数 query，则按旧语义（按空白分词、各词在标题/作者/分类/笔记中以包含方式命中）下推到 SQL。
     */
    public BookPage page(long userId, String query, String q, String status, String sort, Integer page, Integer size) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalizedStatus = status == null ? "" : status.trim();
        if (!normalizedStatus.isEmpty() && !STATUS_SET.contains(normalizedStatus)) {
            errors.put("status", "状态筛选只能为 want、reading 或 read");
        }
        String normalizedSort = sort == null || sort.isBlank() ? "recent" : sort.trim();
        if (!SORT_SET.contains(normalizedSort)) {
            errors.put("sort", "排序方式只能为 recent、title 或 rating");
        }
        int effectivePage = page == null ? 1 : page;
        int effectiveSize = size == null ? DEFAULT_PAGE_SIZE : size;
        if (effectivePage < 1) {
            errors.put("page", "页码必须为大于等于 1 的整数");
        }
        if (effectiveSize < 1 || effectiveSize > MAX_PAGE_SIZE) {
            errors.put("size", "每页数量需为 1–" + MAX_PAGE_SIZE + " 的整数");
        }
        String keyword = q == null ? "" : q.trim();
        if (keyword.length() > MAX_SEARCH_LENGTH) {
            errors.put("q", "搜索关键词不能超过 " + MAX_SEARCH_LENGTH + " 个字符");
        }
        validateQuery(query, errors);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        Filter filter = new Filter(normalizedSort, normalizedStatus, query, keyword);

        StringBuilder where = new StringBuilder(" FROM reader_books WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);
        filter.applyPaged(where, params);

        Long totalValue = jdbcTemplate.queryForObject("SELECT COUNT(*)" + where, Long.class, params.toArray());
        long total = totalValue == null ? 0L : totalValue;

        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + where);
        sql.append(orderBy(normalizedSort)).append(" LIMIT ? OFFSET ?");
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(effectiveSize);
        pageParams.add((long) (effectivePage - 1) * effectiveSize);
        List<BookView> items = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapBook(rs), pageParams.toArray());
        int totalPages = total == 0 ? 0 : (int) ((total + effectiveSize - 1) / effectiveSize);
        return new BookPage(items, effectivePage, effectiveSize, total, totalPages);
    }

    private Filter validate(String status, String sort, String query) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalizedStatus = status == null ? "" : status.trim();
        if (!normalizedStatus.isEmpty() && !STATUS_SET.contains(normalizedStatus)) {
            errors.put("status", "状态筛选只能为 want、reading 或 read");
        }
        String normalizedSort = sort == null || sort.isBlank() ? "recent" : sort.trim();
        if (!SORT_SET.contains(normalizedSort)) {
            errors.put("sort", "排序方式只能为 recent、title 或 rating");
        }
        validateQuery(query, errors);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        return new Filter(normalizedSort, normalizedStatus, query, null);
    }

    private void validateQuery(String query, Map<String, String> errors) {
        if (query == null) {
            return;
        }
        String trimmed = query.trim();
        if (trimmed.length() > maxQueryLength) {
            errors.put("query", "查询内容不能超过 " + maxQueryLength + " 个字符");
        } else if (!trimmed.isEmpty() && trimmed.split("\\s+").length > maxQueryTokens) {
            errors.put("query", "查询词不能超过 " + maxQueryTokens + " 个");
        }
    }

    /** 排序白名单到 SQL 片段的唯一映射，绝不拼接用户输入。 */
    private static String orderBy(String sort) {
        return switch (sort) {
            case "title" -> " ORDER BY title_sort ASC, added_at DESC, id DESC";
            case "rating" -> " ORDER BY CASE WHEN rating IS NULL THEN 1 ELSE 0 END ASC, rating DESC, added_at DESC, id DESC";
            default -> " ORDER BY added_at DESC, id DESC";
        };
    }

    private static String likePrefixPattern(String value) {
        return escapeLike(value.toLowerCase(Locale.ROOT)) + "%";
    }

    /** 已经过校验的查询条件。 */
    private record Filter(String sort, String status, String query, String q) {

        void applyLegacy(StringBuilder sql, List<Object> params) {
            appendStatus(sql, params);
            appendLegacyQuery(sql, params);
        }

        void applyPaged(StringBuilder sql, List<Object> params) {
            appendStatus(sql, params);
            if (!q.isEmpty()) {
                // 前缀匹配：直接比较应用写入的小写列，避免对列套函数；配合 (user_id, 列) B-tree 走范围扫描。
                String pattern = likePrefixPattern(q);
                sql.append(" AND (title_lower LIKE ? ESCAPE '!' OR author_lower LIKE ? ESCAPE '!'"
                        + " OR title_sort LIKE ? ESCAPE '!')");
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
            } else {
                appendLegacyQuery(sql, params);
            }
        }

        private void appendStatus(StringBuilder sql, List<Object> params) {
            if (!status.isEmpty()) {
                sql.append(" AND status = ?");
                params.add(status);
            }
        }

        private void appendLegacyQuery(StringBuilder sql, List<Object> params) {
            if (query == null || query.isBlank()) {
                return;
            }
            // 旧参数 query：按空白分词，多个词之间是 AND；每个词需在书名/作者/分类/笔记之一中以包含方式命中。
            for (String token : query.trim().split("\\s+")) {
                String pattern = "%" + escapeLike(token.toLowerCase(Locale.ROOT)) + "%";
                sql.append(" AND (title_lower LIKE ? ESCAPE '!' OR author_lower LIKE ? ESCAPE '!'"
                        + " OR LOWER(category) LIKE ? ESCAPE '!' OR LOWER(note) LIKE ? ESCAPE '!')");
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
            }
        }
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

        Integer owned = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reader_books WHERE user_id = ?", Integer.class, userId);
        if (owned != null && owned >= maxBooksPerUser) {
            throw ApiException.conflict("个人书架已达上限（" + maxBooksPerUser + " 本），请先删除部分条目");
        }

        // 评分只对已读书籍有意义：非 read 状态一律存 null。
        Integer effectiveRating = "read".equals(status) ? rating : null;
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        jdbcTemplate.update(
                "INSERT INTO reader_books (id, user_id, title, title_sort, title_lower, author, author_lower, "
                        + "category, status, rating, palette, note, added_at, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                id, userId, title, TitleSort.key(title), title.toLowerCase(Locale.ROOT),
                author, author.toLowerCase(Locale.ROOT), category, status, effectiveRating, palette, note, now);
        return new BookView(id, title, author, category, status, effectiveRating, palette, note, now, 0);
    }

    /**
     * 部分更新：只修改请求体里出现的字段；addedAt 永不改变。
     * 书籍改为非 read 状态时评分自动清空；rating 显式传 null 也会清空评分。
     */
    public BookView update(long userId, String id, BookUpdateRequest request, Long expectedVersion) {
        BookView existing = findOwned(userId, id);
        if (expectedVersion != null && expectedVersion != existing.version()) {
            throw ApiException.preconditionFailed("图书已被其他请求修改，请刷新后重试");
        }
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
        boolean unchanged = title.equals(existing.title()) && author.equals(existing.author())
                && category.equals(existing.category()) && status.equals(existing.status())
                && java.util.Objects.equals(effectiveRating, existing.rating())
                && palette.equals(existing.palette()) && note.equals(existing.note());
        if (unchanged) {
            // 空补丁或无实际变化的 PATCH 不应消耗版本号。
            return existing;
        }
        int changed = jdbcTemplate.update(
                "UPDATE reader_books SET title = ?, title_sort = ?, title_lower = ?, author = ?, author_lower = ?, "
                        + "category = ?, status = ?, rating = ?, palette = ?, note = ?, version = version + 1 "
                        + "WHERE id = ? AND user_id = ? AND version = ?",
                title, TitleSort.key(title), title.toLowerCase(Locale.ROOT),
                author, author.toLowerCase(Locale.ROOT), category, status, effectiveRating, palette, note,
                id, userId, existing.version());
        if (changed == 0) {
            if (!existsOwned(userId, id)) {
                throw ApiException.notFound("图书不存在");
            }
            throw ApiException.preconditionFailed("图书已被其他请求修改，请刷新后重试");
        }
        return new BookView(id, title, author, category, status, effectiveRating, palette, note,
                existing.addedAt(), existing.version() + 1);
    }

    public void delete(long userId, String id) {
        int changed = jdbcTemplate.update("DELETE FROM reader_books WHERE id = ? AND user_id = ?", id, userId);
        if (changed == 0) {
            throw ApiException.notFound("图书不存在");
        }
    }

    private BookView findOwned(long userId, String id) {
        List<BookView> found = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM reader_books "
                        + "WHERE id = ? AND user_id = ?",
                (rs, rowNum) -> mapBook(rs), id, userId);
        if (found.isEmpty()) {
            throw ApiException.notFound("图书不存在");
        }
        return found.get(0);
    }

    private boolean existsOwned(long userId, String id) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reader_books WHERE id = ? AND user_id = ?", Integer.class, id, userId);
        return count != null && count > 0;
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
                rs.getLong("added_at"),
                rs.getInt("version"));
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
