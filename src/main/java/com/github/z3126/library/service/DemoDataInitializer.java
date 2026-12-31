package com.github.z3126.library.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.List;
import java.util.UUID;

/**
 * 公开演示数据初始化器。
 *
 * <p>仅当数据库中不存在 {@code demo} 用户时执行一次：创建一个 BCrypt 哈希口令的演示账户，
 * 写入个人书架的 8 本原示例图书，以及明确标注为示例的爱丽丝阅读进度与摘录。
 * 如果 demo 已存在则整体跳过，不覆盖、不重复任何数据；新注册用户不会继承这些数据。</p>
 *
 * <p>demo 账户口令是公开的演示口令（见 README），仅用于本地/作品集演示，不具备任何真实安全性；
 * 本类不会把口令写入日志。</p>
 */
@Component("demoDataInitializer")
@ConditionalOnProperty(name = "app.demo-data.enabled", havingValue = "true", matchIfMissing = false)
public class DemoDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);

    // 公开演示账户（仅本地/作品集演示使用）。
    private static final String DEMO_USERNAME = "demo";
    private static final String DEMO_PASSWORD = "demo1234";
    private static final String DEMO_DISPLAY_NAME = "演示读者";

    private static final List<SeedBook> SEED_BOOKS = List.of(
            new SeedBook("被讨厌的勇气", "岸见一郎、古贺史健", "心理", "reading", null, "forest", "课题分离，先读到这里。"),
            new SeedBook("献给阿尔吉侬的花束", "丹尼尔·凯斯", "小说", "read", 5, "tomato", "有些聪明，让人更孤独。"),
            new SeedBook("代码整洁之道", "Robert C. Martin", "计算机", "reading", null, "blue", "从命名开始，慢慢改。"),
            new SeedBook("小王子", "安托万·德·圣-埃克苏佩里", "文学", "read", 5, "sky", "重要的事，要用心看。"),
            new SeedBook("人类简史", "尤瓦尔·赫拉利", "历史", "want", null, "mustard", "等读完手头这本再开始。"),
            new SeedBook("局外人", "阿尔贝·加缪", "文学", "read", 4, "plum", "荒诞，也许只是诚实。"),
            new SeedBook("也许你该找个人聊聊", "洛莉·戈特利布", "心理", "want", null, "tomato", "难受的时候，先听听自己。"),
            new SeedBook("设计中的设计", "原研哉", "设计", "want", null, "forest", "把习以为常的东西重新看一遍。"));

    private static final String SAMPLE_EBOOK_ID = "alice";
    /** 示例占位 CFI：仅用于演示“读到第一章开头附近”，不声称是真实用户的阅读记录。 */
    private static final String SAMPLE_LOCATION = "epubcfi(/6/4[alice-01]!/4/2/2/1:0)";
    private static final BigDecimal SAMPLE_PERCENTAGE = new BigDecimal("12.50");
    private static final String SAMPLE_EXCERPT = "“What a curious feeling!” said Alice; “I must be shutting up like a telescope.”";
    private static final String SAMPLE_COMMENT = "示例摘录 · 掉进兔子洞后，爱丽丝发现自己正在变小。";

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    public DemoDataInitializer(JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(username) = LOWER(?)", Integer.class, DEMO_USERNAME);
        if (existing != null && existing > 0) {
            log.info("演示账户已存在，跳过演示数据初始化。");
            return;
        }

        long now = System.currentTimeMillis();
        long demoUserId = insertDemoUser(now);
        insertSeedBooks(demoUserId, now);
        insertSampleReadingData(demoUserId, now);
        log.info("已创建公开演示账户 demo（口令见项目 README）及 8 本示例书架、1 条示例阅读进度与 1 条示例摘录。");
    }

    private long insertDemoUser(long now) {
        String passwordHash = passwordEncoder.encode(DEMO_PASSWORD);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO users (username, username_lower, password_hash, display_name, created_at, role) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, DEMO_USERNAME);
            ps.setString(2, DEMO_USERNAME.toLowerCase(java.util.Locale.ROOT));
            ps.setString(3, passwordHash);
            ps.setString(4, DEMO_DISPLAY_NAME);
            ps.setLong(5, now);
            // 演示账户是唯一被赋予 admin 角色的初始账户，用于演示馆藏写操作；仅由本演示初始化器创建。
            ps.setString(6, "admin");
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("创建演示账户后未能取得主键");
        }
        return key.longValue();
    }

    private void insertSeedBooks(long userId, long now) {
        // 列表按加入时间倒序展示：第 1 本（被讨厌的勇气）为最近加入，其后依次更早。
        for (int i = 0; i < SEED_BOOKS.size(); i++) {
            SeedBook seed = SEED_BOOKS.get(i);
            long addedAt = now - i * 1000L;
            insertBookRow(userId, seed.title(), seed.author(), seed.category(), seed.status(), seed.rating(),
                    seed.palette(), seed.note(), addedAt);
        }
    }

    private void insertBookRow(long userId, String title, String author, String category, String status,
                               Integer rating, String palette, String note, long addedAt) {
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO reader_books (id, user_id, title, title_sort, title_lower, author, author_lower, "
                            + "category, status, rating, palette, note, added_at, version) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)");
            ps.setString(1, UUID.randomUUID().toString());
            ps.setLong(2, userId);
            ps.setString(3, title);
            ps.setString(4, TitleSort.key(title));
            ps.setString(5, title.toLowerCase(java.util.Locale.ROOT));
            ps.setString(6, author);
            ps.setString(7, author.toLowerCase(java.util.Locale.ROOT));
            ps.setString(8, category);
            ps.setString(9, status);
            if (rating == null) {
                ps.setNull(10, Types.INTEGER);
            } else {
                ps.setInt(10, rating);
            }
            ps.setString(11, palette);
            ps.setString(12, note);
            ps.setLong(13, addedAt);
            return ps;
        });
    }

    private void insertSampleReadingData(long userId, long now) {
        jdbcTemplate.update(
                "INSERT INTO reading_progress (user_id, ebook_id, location, percentage, updated_at) VALUES (?, ?, ?, ?, ?)",
                userId, SAMPLE_EBOOK_ID, SAMPLE_LOCATION, SAMPLE_PERCENTAGE, now);
        jdbcTemplate.update(
                "INSERT INTO reader_notes (user_id, ebook_id, excerpt, comment, location, percentage, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                userId, SAMPLE_EBOOK_ID, SAMPLE_EXCERPT, SAMPLE_COMMENT, SAMPLE_LOCATION, SAMPLE_PERCENTAGE, now - 1000L);
    }

    private record SeedBook(String title, String author, String category, String status, Integer rating,
                            String palette, String note) {
    }
}
