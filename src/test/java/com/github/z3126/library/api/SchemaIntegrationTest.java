package com.github.z3126.library.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SchemaIntegrationTest extends ApiTestSupport {

    @Autowired
    private DataSource dataSource;

    @Test
    void schemaSqlIsIdempotentKeepsDataAndDeclaresEveryTableTheApiUses() {
        for (String table : List.of("users", "auth_tokens", "reader_books", "books", "reading_progress", "reader_notes")) {
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                    .as("表 " + table + " 应存在").isNotNull();
        }

        // 构造跨表数据：用户、令牌、个人书架、馆藏、进度、笔记
        Registration user = registerFresh();
        String token = user.token();
        String bookId = createBook(token, book("再次运行 schema 的书", "作者", "文学", "reading", null, "sky", "笔记"));
        Response catalog = post("/api/catalog/books", token,
                catalogBook("再次运行 schema 的馆藏", "作者", "计算机", uniqueIsbn13(), 66, 3));
        assertThat(catalog.status()).as(catalog.body()).isEqualTo(201);
        long catalogId = json(catalog).path("id").asLong();
        // 馆藏是全部登录用户共享的数据，因此这里只比较“再次执行 schema 前后”的行数，不假设全局表为空。
        int catalogRowsBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books", Integer.class);
        assertThat(put("/api/reader/progress/alice", token,
                Map.of("location", "epubcfi(/6/4[alice-01]!/4/2/2/1:0)", "percentage", 42.5)).status()).isEqualTo(200);
        Response note = post("/api/reader/notes", token,
                Map.of("ebookId", "alice", "excerpt", "摘录", "comment", "批注", "location", "cfi-loc", "percentage", 42.5));
        assertThat(note.status()).as(note.body()).isEqualTo(201);

        // 以脚本方式再次执行 schema.sql：不能报错（CREATE TABLE IF NOT EXISTS），不能清空已有数据
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);

        assertThat(json(get("/api/auth/me", token)).path("username").asText()).isEqualTo(user.username());
        Response shelf = get("/api/books", token);
        assertThat(shelf.status()).as(shelf.body()).isEqualTo(200);
        assertThat(json(shelf)).hasSize(1);
        assertThat(json(shelf).get(0).path("id").asText()).isEqualTo(bookId);
        assertThat(json(shelf).get(0).path("title").asText()).isEqualTo("再次运行 schema 的书");
        assertThat(json(shelf).get(0).path("note").asText()).isEqualTo("笔记");

        Response catalogAfter = get("/api/catalog/books", token);
        assertThat(json(catalogAfter)).hasSize(catalogRowsBefore);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books", Integer.class)).isEqualTo(catalogRowsBefore);
        assertThat(json(catalogAfter)).anySatisfy(book -> {
            assertThat(book.path("id").asLong()).isEqualTo(catalogId);
            assertThat(book.path("title").asText()).isEqualTo("再次运行 schema 的馆藏");
        });

        assertThat(json(get("/api/reader/progress", token))).hasSize(1);
        assertThat(json(get("/api/reader/progress", token)).get(0).path("percentage").decimalValue()).isEqualByComparingTo("42.50");
        assertThat(json(get("/api/reader/notes", token))).hasSize(1);
        assertThat(json(get("/api/reader/notes", token)).get(0).path("comment").asText()).isEqualTo("批注");

        // 令牌仍有效，重复执行不会重建 demo 数据或用户
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, user.username())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reader_books WHERE user_id = ?", Integer.class, user.userId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reading_progress WHERE user_id = ?", Integer.class, user.userId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reader_notes WHERE user_id = ?", Integer.class, user.userId())).isEqualTo(1);

        // 重复执行脚本后接口仍可继续写入
        Response secondNote = post("/api/reader/notes", token, Map.of("ebookId", "alice", "excerpt", "x"));
        assertThat(secondNote.status()).isEqualTo(201);
        assertThat(json(get("/api/reader/notes", token))).hasSize(2);
    }
}
