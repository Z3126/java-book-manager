package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.dto.CatalogDtos.CatalogBookCreateRequest;
import com.github.z3126.library.dto.CatalogDtos.CatalogBookUpdateRequest;
import com.github.z3126.library.dto.CatalogDtos.CatalogBookView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 图书馆馆藏（独立的 books 表，全部登录用户共享的目录数据），与个人书架 reader_books 完全分离。
 * 个人书架里的条目不会出现在馆藏里，删除馆藏也不影响任何人的个人书架。
 */
@Service
public class CatalogService {

    /** 与旧控制台 BookValidator 一致：ISBN-10（末位可为 X）或 ISBN-13 的纯数字格式校验。 */
    private static final Pattern ISBN_10 = Pattern.compile("^\\d{9}[\\dX]$");
    private static final Pattern ISBN_13 = Pattern.compile("^\\d{13}$");
    private static final BigDecimal MAX_PRICE = new BigDecimal("999999.99");
    private static final int MAX_STOCK = 999_999_999;
    private static final String ISBN_CONFLICT_MESSAGE = "ISBN 已存在于馆藏中";
    private static final String SELECT_COLUMNS = "SELECT id, title, author, category, isbn, price, stock FROM books";

    private final JdbcTemplate jdbcTemplate;

    public CatalogService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CatalogBookView> list() {
        return jdbcTemplate.query(SELECT_COLUMNS + " ORDER BY id ASC", (rs, rowNum) -> mapBook(rs));
    }

    public CatalogBookView get(long id) {
        List<CatalogBookView> found = jdbcTemplate.query(SELECT_COLUMNS + " WHERE id = ?",
                (rs, rowNum) -> mapBook(rs), id);
        if (found.isEmpty()) {
            throw ApiException.notFound("馆藏图书不存在");
        }
        return found.get(0);
    }

    public CatalogBookView create(CatalogBookCreateRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        String title = validateTitle(errors, request.title());
        String author = validateAuthor(errors, request.author());
        String category = validateCategory(errors, request.category());
        String isbn = validateIsbn(errors, request.isbn());
        BigDecimal price = validatePrice(errors, request.price());
        Integer stock = validateStock(errors, request.stock());
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        final String[] generatedKey = new String[1];
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO books (title, author, category, isbn, price, stock) VALUES (?, ?, ?, ?, ?, ?)",
                        new String[]{"id"});
                ps.setString(1, title);
                ps.setString(2, author);
                ps.setString(3, category);
                ps.setString(4, isbn);
                ps.setBigDecimal(5, price);
                ps.setInt(6, stock);
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            if (key == null) {
                throw new IllegalStateException("新增馆藏后未能取得主键");
            }
            generatedKey[0] = String.valueOf(key.longValue());
        } catch (DataIntegrityViolationException e) {
            // isbn 列上的唯一约束兜底（包括并发写入的场景）。
            throw ApiException.conflict(ISBN_CONFLICT_MESSAGE);
        }
        return get(Long.parseLong(generatedKey[0]));
    }

    /**
     * 部分更新：仅修改请求体里出现的字段，未出现的字段保持原值。
     */
    public CatalogBookView update(long id, CatalogBookUpdateRequest request) {
        CatalogBookView existing = get(id);
        Map<String, String> errors = new LinkedHashMap<>();

        String title = existing.title();
        if (request.has("title")) {
            String value = validateTitle(errors, request.text("title"));
            if (value != null) {
                title = value;
            }
        }
        String author = existing.author();
        if (request.has("author")) {
            String value = validateAuthor(errors, request.text("author"));
            if (value != null) {
                author = value;
            }
        }
        String category = existing.category();
        if (request.has("category")) {
            String value = validateCategory(errors, request.text("category"));
            if (value != null) {
                category = value;
            }
        }
        String isbn = existing.isbn();
        if (request.has("isbn")) {
            // isbn 显式传 null 或空白字符串表示清空 ISBN；不合法时保留原值并报字段错误。
            String raw = request.text("isbn");
            if (raw == null || raw.isBlank()) {
                isbn = null;
            } else {
                String value = validateIsbn(errors, raw);
                if (value != null) {
                    isbn = value;
                }
            }
        }
        BigDecimal price = existing.price();
        if (request.has("price")) {
            BigDecimal value = validatePrice(errors, request.decimal("price"));
            if (value != null) {
                price = value;
            }
        }
        Integer stock = existing.stock();
        if (request.has("stock")) {
            Integer value = validateStock(errors, request.integer("stock"));
            if (value != null) {
                stock = value;
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        try {
            int changed = jdbcTemplate.update(
                    "UPDATE books SET title = ?, author = ?, category = ?, isbn = ?, price = ?, stock = ? WHERE id = ?",
                    title, author, category, isbn, price, stock, id);
            if (changed == 0) {
                throw ApiException.notFound("馆藏图书不存在");
            }
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict(ISBN_CONFLICT_MESSAGE);
        }
        return get(id);
    }

    public void delete(long id) {
        int changed = jdbcTemplate.update("DELETE FROM books WHERE id = ?", id);
        if (changed == 0) {
            throw ApiException.notFound("馆藏图书不存在");
        }
    }

    /** 规范化 ISBN：去掉空白与连字符后转大写（ISBN-10 末位 x → X）；空白视为未填写（null）。 */
    public static String normalizeIsbn(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
    }

    private static boolean isValidIsbn(String normalized) {
        return ISBN_10.matcher(normalized).matches() || ISBN_13.matcher(normalized).matches();
    }

    private static String validateTitle(Map<String, String> errors, String raw) {
        if (raw == null || raw.isBlank()) {
            errors.put("title", "书名不能为空");
            return null;
        }
        String value = raw.trim();
        if (value.length() > 100) {
            errors.put("title", "书名不能超过 100 个字符");
            return null;
        }
        return value;
    }

    private static String validateAuthor(Map<String, String> errors, String raw) {
        if (raw == null || raw.isBlank()) {
            errors.put("author", "作者不能为空");
            return null;
        }
        String value = raw.trim();
        if (value.length() > 60) {
            errors.put("author", "作者不能超过 60 个字符");
            return null;
        }
        return value;
    }

    private static String validateCategory(Map<String, String> errors, String raw) {
        if (raw == null || raw.isBlank()) {
            // 馆藏分类是自由文本，未填写时归入“其他”。
            return "其他";
        }
        String value = raw.trim();
        if (value.length() > 30) {
            errors.put("category", "分类不能超过 30 个字符");
            return null;
        }
        return value;
    }

    private static String validateIsbn(Map<String, String> errors, String raw) {
        String normalized = normalizeIsbn(raw);
        if (normalized == null) {
            return null;
        }
        if (!isValidIsbn(normalized)) {
            errors.put("isbn", "ISBN 格式不正确：应为 10 位（末位可为 X）或 13 位数字");
            return null;
        }
        return normalized;
    }

    private static BigDecimal validatePrice(Map<String, String> errors, BigDecimal raw) {
        if (raw == null) {
            errors.put("price", "价格不能为空");
            return null;
        }
        if (raw.signum() < 0) {
            errors.put("price", "价格不能为负数");
            return null;
        }
        if (raw.compareTo(MAX_PRICE) > 0) {
            errors.put("price", "价格不能超过 999999.99");
            return null;
        }
        if (raw.stripTrailingZeros().scale() > 2) {
            errors.put("price", "价格最多保留两位小数");
            return null;
        }
        return raw.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static Integer validateStock(Map<String, String> errors, Integer raw) {
        if (raw == null) {
            errors.put("stock", "库存不能为空");
            return null;
        }
        if (raw < 0) {
            errors.put("stock", "库存不能为负数");
            return null;
        }
        if (raw > MAX_STOCK) {
            errors.put("stock", "库存数值过大");
            return null;
        }
        return raw;
    }

    private static CatalogBookView mapBook(ResultSet rs) throws SQLException {
        return new CatalogBookView(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("author"),
                rs.getString("category"),
                rs.getString("isbn"),
                rs.getBigDecimal("price"),
                rs.getInt("stock"));
    }
}
