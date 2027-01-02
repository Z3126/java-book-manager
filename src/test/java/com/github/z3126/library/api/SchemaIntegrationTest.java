package com.github.z3126.library.api;

import com.github.z3126.library.service.TitleSort;
import com.github.z3126.library.service.TitleSortBackfill;
import com.github.z3126.library.support.SchemaProbe;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Flyway 版本化迁移的自动化验证：
 * 1) 空库 V1→V2→V3 全量迁移，表/列/索引/约束齐全，重复 migrate 不重跑、不清数据；
 * 2) 旧 H2 库（只有业务表、没有 flyway_schema_history）走 baseline-on-migrate：建立 V1 基线，随后只执行 V2/V3，老数据保留、
 *    老用户默认 role=reader，拼音排序键由启动回填器补齐；
 * 3) 正在运行的测试上下文确实由 Flyway 建表（spring.sql.init 已关闭），历史表记录 V1/V2/V3 全部成功。
 */
class SchemaIntegrationTest extends ApiTestSupport {

    private static final AtomicInteger DB_SEQ = new AtomicInteger();

    @Autowired
    private JdbcTemplate sharedJdbc;

    private DriverManagerDataSource freshH2(String prefix) {
        String name = prefix + "_" + DB_SEQ.incrementAndGet() + "_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:" + name + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        return ds;
    }

    private Flyway flyway(DriverManagerDataSource ds) {
        return Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .baselineDescription("baseline")
                .load();
    }

    @Test
    void emptyDatabaseMigratesV1ToV4WithAllTablesIndexesAndConstraints() {
        DriverManagerDataSource ds = freshH2("flyway_empty");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        Flyway flyway = flyway(ds);

        var result = flyway.migrate();

        assertThat(result.migrationsExecuted).as("空库应依次执行 V1、V2、V3、V4").isEqualTo(4);
        assertThat(flyway.info().current().getVersion().getVersion()).as("迁移后 schema 版本").isEqualTo("4");
        for (String table : List.of("users", "auth_tokens", "reader_books", "books", "reading_progress", "reader_notes",
                "login_attempts", "auth_rate_limits", "flyway_schema_history")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                    .as("表 " + table + " 应存在").isNotNull();
        }

        // V2：users.role 默认 reader 且受 CHECK 约束
        jdbc.update("INSERT INTO users (username, username_lower, password_hash, display_name, created_at) VALUES (?, ?, ?, ?, ?)",
                "legacy_user", "legacy_user", "hash", "老用户", 1_700_000_000_000L);
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE username = 'legacy_user'", String.class)).isEqualTo("reader");
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET role = 'superuser' WHERE username = 'legacy_user'"))
                .as("CHECK 约束必须拒绝 reader/admin 之外的角色").isInstanceOf(DataIntegrityViolationException.class);

        // V2：分页/筛选/令牌/馆藏检索索引
        assertThat(SchemaProbe.hasIndex(ds, "reader_books", "idx_reader_books_user_added")).as("reader_books(user_added) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "reader_books", "idx_reader_books_user_status")).as("reader_books(user_status) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "auth_tokens", "idx_auth_tokens_user_created")).as("auth_tokens(user_created) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "auth_tokens", "idx_auth_tokens_expires_at")).as("auth_tokens(expires_at) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "books", "idx_books_title")).as("books(title) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "books", "idx_books_author")).as("books(author) 索引").isTrue();
        assertThat(SchemaProbe.hasIndex(ds, "reader_books", "idx_reader_books_user_titlesort")).as("reader_books(user_title_sort) 索引").isTrue();

        // V3：title_sort 列存在（V1/V2 刚建的表还没有数据，回填器应为空操作）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reader_books WHERE title_sort IS NULL", Integer.class)).isZero();
        new TitleSortBackfill(jdbc).run(null);

        // 再次 migrate：无待执行迁移，不报错、不重跑
        var second = flyway.migrate();
        assertThat(second.migrationsExecuted).isZero();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("4");
        assertThat(flyway.info().current().getVersion()).isEqualTo(MigrationVersion.fromVersion("4"));
        List<String> applied = java.util.Arrays.stream(flyway.info().applied())
                .map(MigrationInfo::getVersion).map(MigrationVersion::getVersion).toList();
        assertThat(applied).containsExactly("1", "2", "3", "4");
    }

    @Test
    void legacyDatabaseWithoutHistoryIsBaselinedThenUpgradedToV4PreservingData() {
        DriverManagerDataSource ds = freshH2("flyway_legacy");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        // 模拟旧版本应用：只有 V1 基线脚本建出的业务表（没有 flyway_schema_history、users 没有 role、reader_books 没有 title_sort）
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__baseline.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(ds);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'flyway_schema_history'", Integer.class))
                .isZero();

        long now = 1_700_000_000_000L;
        jdbc.update("INSERT INTO users (username, password_hash, display_name, created_at) VALUES (?, ?, ?, ?)",
                "old_reader", "$2a$10$abcdefghijklmnopqrstuuuuuuuuuuuuuuuuuuuuuuuuuuuuuuuuuu", "旧读者", now);
        long userId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'old_reader'", Long.class);
        long catalogId = 0;
        jdbc.update("INSERT INTO books (title, author, category, isbn, price, stock) VALUES (?, ?, ?, ?, ?, ?)",
                "旧馆藏", "旧作者", "文学", "9787536692930", new java.math.BigDecimal("12.50"), 2);
        catalogId = jdbc.queryForObject("SELECT id FROM books WHERE isbn = '9787536692930'", Long.class);
        jdbc.update("INSERT INTO reader_books (id, user_id, title, author, category, status, rating, palette, note, added_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "legacy-book-1", userId, "三体", "刘慈欣", "科幻", "reading", 5, "forest", "旧笔记", now);
        jdbc.update("INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                "legacy-token-hash", userId, now + 86_400_000L, now);
        jdbc.update("INSERT INTO reading_progress (user_id, ebook_id, location, percentage, updated_at) VALUES (?, ?, ?, ?, ?)",
                userId, "alice", "cfi(/6/2)", new java.math.BigDecimal("42.50"), now);
        jdbc.update("INSERT INTO reader_notes (user_id, ebook_id, excerpt, comment, location, percentage, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                userId, "alice", "摘录", "旧批注", "cfi(/6/2)", new java.math.BigDecimal("42.50"), now);

        Flyway flyway = flyway(ds);
        var result = flyway.migrate();

        // 旧库有业务表无历史：baseline V1（不计入 migrationsExecuted），随后只执行 V2、V3、V4
        assertThat(result.migrationsExecuted).as("旧库只应执行 V2、V3、V4；V1 以基线方式标记").isEqualTo(3);
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("4");
        var applied = java.util.Arrays.stream(flyway.info().applied()).toList();
        assertThat(applied.get(0).getType().name()).isEqualTo("BASELINE");
        assertThat(applied.get(0).getVersion().getVersion()).isEqualTo("1");
        assertThat(applied.get(0).getDescription()).isEqualTo("baseline");
        assertThat(applied).extracting(info -> info.getVersion().getVersion()).containsExactly("1", "2", "3", "4");
        assertThat(applied.subList(1, 4)).allSatisfy(info -> assertThat(info.getState().name()).isEqualTo("SUCCESS"));

        // 老数据完整保留；老用户 role 取迁移列默认值 reader
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, userId)).isEqualTo("reader");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT display_name FROM users WHERE id = ?", String.class, userId)).isEqualTo("旧读者");
        assertThat(jdbc.queryForObject("SELECT title FROM books WHERE id = ?", String.class, catalogId)).isEqualTo("旧馆藏");
        assertThat(jdbc.queryForObject("SELECT title FROM reader_books WHERE id = 'legacy-book-1'", String.class)).isEqualTo("三体");
        assertThat(jdbc.queryForObject("SELECT note FROM reader_books WHERE id = 'legacy-book-1'", String.class)).isEqualTo("旧笔记");
        assertThat(jdbc.queryForObject("SELECT token_hash FROM auth_tokens WHERE user_id = ?", String.class, userId)).isEqualTo("legacy-token-hash");
        assertThat(jdbc.queryForObject("SELECT location FROM reading_progress WHERE user_id = ?", String.class, userId)).isEqualTo("cfi(/6/2)");
        assertThat(jdbc.queryForObject("SELECT comment FROM reader_notes WHERE user_id = ?", String.class, userId)).isEqualTo("旧批注");

        // V3 新增 title_sort 对老数据为 NULL：启动回填器补齐拼音排序键，且幂等
        assertThat(jdbc.queryForObject("SELECT title_sort FROM reader_books WHERE id = 'legacy-book-1'", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT username_lower FROM users WHERE id = ?", String.class, userId)).isEqualTo("old_reader");
        assertThat(jdbc.queryForObject("SELECT version FROM reader_books WHERE id = 'legacy-book-1'", Integer.class)).isZero();
        TitleSortBackfill backfill = new TitleSortBackfill(jdbc);
        backfill.run(null);
        String expectedKey = TitleSort.key("三体");
        assertThat(jdbc.queryForObject("SELECT title_sort FROM reader_books WHERE id = 'legacy-book-1'", String.class)).isEqualTo(expectedKey);
        assertThat(expectedKey).isEqualTo("santi");
        backfill.run(null);
        assertThat(jdbc.queryForObject("SELECT title_sort FROM reader_books WHERE id = 'legacy-book-1'", String.class)).isEqualTo(expectedKey);

        // 老用户 role 被约束保护；再次 migrate 无新迁移
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET role = 'owner' WHERE id = ?", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        var again = flyway.migrate();
        assertThat(again.migrationsExecuted).isZero();
    }

    @Test
    void runningApplicationSchemaIsManagedByFlywayWithAllMigrationsApplied() {
        // 共享测试上下文不使用 spring.sql.init，表由 Flyway 建出。历史表的名字由 Flyway 以小写带引号方式写入，
        // `version`/`success` 这类名字在两库里又都是保留字附近的名字，因此统一按驱动支持的引号拼装，
        // 既不写死 H2 的双引号，也不写死 MySQL 的反引号。
        var ds = sharedJdbc.getDataSource();
        String history = SchemaProbe.quoteIdentifier(ds, "flyway_schema_history");
        String version = SchemaProbe.quoteIdentifier(ds, "version");
        String success = SchemaProbe.quoteIdentifier(ds, "success");
        String rank = SchemaProbe.quoteIdentifier(ds, "installed_rank");
        List<String> versions = sharedJdbc.queryForList(
                "SELECT " + version + " FROM " + history + " WHERE " + success + " = TRUE AND " + version
                        + " IS NOT NULL ORDER BY " + rank,
                String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4");
        assertThat(sharedJdbc.queryForObject(
                "SELECT COUNT(*) FROM " + history + " WHERE " + success + " = FALSE", Integer.class)).isZero();
        assertThat(SchemaProbe.hasIndex(ds, "reader_books", "idx_reader_books_user_titlesort"))
                .as("运行中的 schema 应带 reader_books(user_title_sort) 索引")
                .isTrue();
        assertThat(SchemaProbe.hasColumn(ds, "users", "role"))
                .as("运行中的 schema 应带 users.role 列")
                .isTrue();
    }
}
