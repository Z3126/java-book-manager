package com.github.z3126.library.api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 每用户书架与笔记配额：独立上下文，避免影响其它测试的大量造数。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.quota.max-books=1",
        "app.quota.max-notes=1",
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:reading_workspace_quota;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class QuotaIntegrationTest extends ApiTestSupport {

    @Test
    void booksAndNotesAreRejectedAfterThePerUserQuotaIsReached() {
        Registration user = registerFresh();
        String token = user.token();
        assertThat(post("/api/books", token,
                book("配额内", "作者", "文学", "want", null, "forest", "")).status()).isEqualTo(201);
        Response secondBook = post("/api/books", token,
                book("超配额", "作者", "文学", "want", null, "forest", ""));
        assertError(secondBook, 409);
        assertThat(json(secondBook).path("error").asText()).contains("上限");
        assertThat(json(get("/api/books", token))).hasSize(1);

        assertThat(post("/api/reader/notes", token,
                Map.of("ebookId", "alice", "excerpt", "第一条")).status()).isEqualTo(201);
        Response secondNote = post("/api/reader/notes", token,
                Map.of("ebookId", "alice", "excerpt", "第二条"));
        assertError(secondNote, 409);
        assertThat(json(secondNote).path("error").asText()).contains("上限");
        assertThat(json(get("/api/reader/notes", token))).hasSize(1);
    }
}
