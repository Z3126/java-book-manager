package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.dto.ReaderDtos.NoteCreateRequest;
import com.github.z3126.library.dto.ReaderDtos.NoteUpdateRequest;
import com.github.z3126.library.dto.ReaderDtos.NoteView;
import com.github.z3126.library.dto.ReaderDtos.ProgressRequest;
import com.github.z3126.library.dto.ReaderDtos.ProgressView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阅读同步：阅读进度（每用户每本书最多一行，upsert）与读书笔记（增改删查）。
 * 所有读写都带 user_id 条件，不同用户的进度与笔记互不可见。
 */
@Service
public class ReaderService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int MAX_LOCATION = 255;
    private static final int MAX_EXCERPT = 1000;
    private static final int MAX_COMMENT = 500;

    private static final String PROGRESS_COLUMNS = "SELECT ebook_id, location, percentage, updated_at FROM reading_progress";
    private static final String NOTE_COLUMNS =
            "SELECT id, ebook_id, excerpt, comment, location, percentage, created_at FROM reader_notes";

    private final JdbcTemplate jdbcTemplate;
    private final EbookCatalog ebookCatalog;
    private final int maxNotesPerUser;

    public ReaderService(JdbcTemplate jdbcTemplate, EbookCatalog ebookCatalog,
                         @Value("${app.quota.max-notes:5000}") int maxNotesPerUser) {
        if (maxNotesPerUser <= 0) {
            throw new IllegalArgumentException("笔记配额必须为正数");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.ebookCatalog = ebookCatalog;
        this.maxNotesPerUser = maxNotesPerUser;
    }

    // ---------------------------------------------------------------- 阅读进度

    /** 当前用户的全部阅读进度，按电子书 ID 升序（与公开目录的顺序一致）。 */
    public List<ProgressView> listProgress(long userId) {
        return jdbcTemplate.query(
                PROGRESS_COLUMNS + " WHERE user_id = ? ORDER BY ebook_id ASC",
                (rs, rowNum) -> mapProgress(rs), userId);
    }

    /** 某本电子书仅属于指定用户的进度；未开始阅读时返回 null。 */
    public ProgressView findProgress(long userId, String ebookId) {
        List<ProgressView> found = jdbcTemplate.query(
                PROGRESS_COLUMNS + " WHERE user_id = ? AND ebook_id = ?",
                (rs, rowNum) -> mapProgress(rs), userId, ebookId);
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * 保存阅读进度：同一用户同一本书只保留最新一条（不存在则插入，存在则更新）。
     * 使用 UPDATE→INSERT→冲突再 UPDATE 的可移植写法，不依赖特定数据库的 UPSERT 语法。
     */
    public ProgressView upsertProgress(long userId, String ebookId, ProgressRequest request) {
        if (!ebookCatalog.exists(ebookId)) {
            throw ApiException.notFound("电子书不存在");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String location = request.location() == null ? "" : request.location().trim();
        if (location.length() > MAX_LOCATION) {
            errors.put("location", "阅读位置不能超过 " + MAX_LOCATION + " 个字符");
        }
        BigDecimal percentage = validatePercentage(errors, request.percentage(), true);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        long now = System.currentTimeMillis();
        int updated = updateProgressRow(userId, ebookId, location, percentage, now);
        if (updated == 0) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO reading_progress (user_id, ebook_id, location, percentage, updated_at) VALUES (?, ?, ?, ?, ?)",
                        userId, ebookId, location, percentage, now);
            } catch (DuplicateKeyException race) {
                // 并发首次保存同一本书：另一请求已经插入，改为更新即可。
                now = System.currentTimeMillis();
                updateProgressRow(userId, ebookId, location, percentage, now);
            }
        }
        return new ProgressView(ebookId, location, percentage, now);
    }

    private int updateProgressRow(long userId, String ebookId, String location, BigDecimal percentage, long updatedAt) {
        return jdbcTemplate.update(
                "UPDATE reading_progress SET location = ?, percentage = ?, updated_at = ? WHERE user_id = ? AND ebook_id = ?",
                location, percentage, updatedAt, userId, ebookId);
    }

    // ---------------------------------------------------------------- 读书笔记

    /** 当前用户的笔记，可按电子书过滤，最新的在前。 */
    public List<NoteView> listNotes(long userId, String ebookIdFilter) {
        StringBuilder sql = new StringBuilder(NOTE_COLUMNS + " WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);
        if (ebookIdFilter != null && !ebookIdFilter.isBlank()) {
            if (!ebookCatalog.exists(ebookIdFilter)) {
                Map<String, String> errors = new LinkedHashMap<>();
                errors.put("ebookId", "电子书不存在");
                throw ApiException.validation(errors);
            }
            sql.append(" AND ebook_id = ?");
            params.add(ebookIdFilter);
        }
        sql.append(" ORDER BY created_at DESC, id DESC");
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapNote(rs), params.toArray());
    }

    public NoteView createNote(long userId, NoteCreateRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();

        String ebookId = request.ebookId() == null ? null : request.ebookId().trim();
        if (ebookId == null || ebookId.isEmpty()) {
            errors.put("ebookId", "电子书不能为空");
        } else if (!ebookCatalog.exists(ebookId)) {
            errors.put("ebookId", "电子书不存在");
        }

        String excerpt = request.excerpt() == null ? null : request.excerpt().trim();
        if (excerpt == null || excerpt.isEmpty()) {
            errors.put("excerpt", "摘录不能为空");
        } else if (excerpt.length() > MAX_EXCERPT) {
            errors.put("excerpt", "摘录不能超过 " + MAX_EXCERPT + " 个字符");
        }

        String comment = request.comment() == null ? "" : request.comment().trim();
        if (comment.length() > MAX_COMMENT) {
            errors.put("comment", "批注不能超过 " + MAX_COMMENT + " 个字符");
        }

        String location = request.location() == null ? "" : request.location().trim();
        if (location.length() > MAX_LOCATION) {
            errors.put("location", "阅读位置不能超过 " + MAX_LOCATION + " 个字符");
        }

        // 新建时省略 percentage 视为 0（从书首开始）；显式提供则必须落在 0–100。
        BigDecimal percentage = validatePercentage(errors, request.percentage(), false);
        if (percentage == null) {
            percentage = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        Integer owned = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reader_notes WHERE user_id = ?", Integer.class, userId);
        if (owned != null && owned >= maxNotesPerUser) {
            throw ApiException.conflict("阅读笔记已达上限（" + maxNotesPerUser + " 条），请先删除部分笔记");
        }

        long now = System.currentTimeMillis();
        final String finalEbookId = ebookId;
        final String finalExcerpt = excerpt;
        final String finalComment = comment;
        final String finalLocation = location;
        final BigDecimal finalPercentage = percentage;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO reader_notes (user_id, ebook_id, excerpt, comment, location, percentage, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, userId);
            ps.setString(2, finalEbookId);
            ps.setString(3, finalExcerpt);
            ps.setString(4, finalComment);
            ps.setString(5, finalLocation);
            ps.setBigDecimal(6, finalPercentage);
            ps.setLong(7, now);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("新增笔记后未能取得主键");
        }
        return new NoteView(key.longValue(), finalEbookId, finalExcerpt, finalComment, finalLocation, finalPercentage, now);
    }

    /**
     * 部分更新笔记：只改动出现的字段；ebookId、createdAt 不可更改。
     * comment/location 显式传 null 视为清空为 ""；excerpt/percentage 不允许为 null。
     */
    public NoteView updateNote(long userId, long noteId, NoteUpdateRequest request) {
        NoteView existing = findOwnedNote(userId, noteId);
        Map<String, String> errors = new LinkedHashMap<>();

        String excerpt = existing.excerpt();
        if (request.has("excerpt")) {
            String raw = request.text("excerpt");
            if (raw == null || raw.isBlank()) {
                errors.put("excerpt", "摘录不能为空");
            } else {
                String value = raw.trim();
                if (value.length() > MAX_EXCERPT) {
                    errors.put("excerpt", "摘录不能超过 " + MAX_EXCERPT + " 个字符");
                } else {
                    excerpt = value;
                }
            }
        }
        String comment = existing.comment();
        if (request.has("comment")) {
            String raw = request.text("comment");
            String value = raw == null ? "" : raw.trim();
            if (value.length() > MAX_COMMENT) {
                errors.put("comment", "批注不能超过 " + MAX_COMMENT + " 个字符");
            } else {
                comment = value;
            }
        }
        String location = existing.location();
        if (request.has("location")) {
            String raw = request.text("location");
            String value = raw == null ? "" : raw.trim();
            if (value.length() > MAX_LOCATION) {
                errors.put("location", "阅读位置不能超过 " + MAX_LOCATION + " 个字符");
            } else {
                location = value;
            }
        }
        BigDecimal percentage = existing.percentage();
        if (request.has("percentage")) {
            BigDecimal value = validatePercentage(errors, request.decimal("percentage"), true);
            if (value != null) {
                percentage = value;
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        int changed = jdbcTemplate.update(
                "UPDATE reader_notes SET excerpt = ?, comment = ?, location = ?, percentage = ? WHERE id = ? AND user_id = ?",
                excerpt, comment, location, percentage, noteId, userId);
        if (changed == 0) {
            throw ApiException.notFound("笔记不存在");
        }
        return new NoteView(noteId, existing.ebookId(), excerpt, comment, location, percentage, existing.createdAt());
    }

    public void deleteNote(long userId, long noteId) {
        int changed = jdbcTemplate.update("DELETE FROM reader_notes WHERE id = ? AND user_id = ?", noteId, userId);
        if (changed == 0) {
            throw ApiException.notFound("笔记不存在");
        }
    }

    private NoteView findOwnedNote(long userId, long noteId) {
        List<NoteView> found = jdbcTemplate.query(NOTE_COLUMNS + " WHERE id = ? AND user_id = ?",
                (rs, rowNum) -> mapNote(rs), noteId, userId);
        if (found.isEmpty()) {
            throw ApiException.notFound("笔记不存在");
        }
        return found.get(0);
    }

    // ---------------------------------------------------------------- 校验与映射

    /**
     * 校验并归一化百分比：落在 0–100（含边界），统一保留两位小数（四舍五入）。
     *
     * @param required 为 true 时 null 报错；为 false 时 null 返回 null 由调用方决定默认值
     */
    private static BigDecimal validatePercentage(Map<String, String> errors, BigDecimal raw, boolean required) {
        if (raw == null) {
            if (required) {
                errors.put("percentage", "阅读进度不能为空");
            }
            return null;
        }
        if (raw.compareTo(BigDecimal.ZERO) < 0 || raw.compareTo(HUNDRED) > 0) {
            errors.put("percentage", "阅读进度需在 0–100 之间");
            return null;
        }
        return raw.setScale(2, RoundingMode.HALF_UP);
    }

    private static ProgressView mapProgress(ResultSet rs) throws SQLException {
        return new ProgressView(
                rs.getString("ebook_id"),
                rs.getString("location"),
                rs.getBigDecimal("percentage"),
                rs.getLong("updated_at"));
    }

    private static NoteView mapNote(ResultSet rs) throws SQLException {
        return new NoteView(
                rs.getLong("id"),
                rs.getString("ebook_id"),
                rs.getString("excerpt"),
                rs.getString("comment"),
                rs.getString("location"),
                rs.getBigDecimal("percentage"),
                rs.getLong("created_at"));
    }
}
