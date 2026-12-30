package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DemoDataIntegrationTest extends ApiTestSupport {

    private record Seed(String title, String author, String category, String status, Integer rating, String palette, String note) {
    }

    private static final List<Seed> SEEDS = List.of(
            new Seed("被讨厌的勇气", "岸见一郎、古贺史健", "心理", "reading", null, "forest", "课题分离，先读到这里。"),
            new Seed("献给阿尔吉侬的花束", "丹尼尔·凯斯", "小说", "read", 5, "tomato", "有些聪明，让人更孤独。"),
            new Seed("代码整洁之道", "Robert C. Martin", "计算机", "reading", null, "blue", "从命名开始，慢慢改。"),
            new Seed("小王子", "安托万·德·圣-埃克苏佩里", "文学", "read", 5, "sky", "重要的事，要用心看。"),
            new Seed("人类简史", "尤瓦尔·赫拉利", "历史", "want", null, "mustard", "等读完手头这本再开始。"),
            new Seed("局外人", "阿尔贝·加缪", "文学", "read", 4, "plum", "荒诞，也许只是诚实。"),
            new Seed("也许你该找个人聊聊", "洛莉·戈特利布", "心理", "want", null, "tomato", "难受的时候，先听听自己。"),
            new Seed("设计中的设计", "原研哉", "设计", "want", null, "forest", "把习以为常的东西重新看一遍。")
    );

    @Autowired
    private ApplicationContext applicationContext;

    private List<String> titlesOf(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        List<String> titles = new ArrayList<>();
        json(response).forEach(node -> titles.add(node.path("title").asText()));
        return titles;
    }

    @Test
    void demoAccountHasTheOriginalEightBookShelfAndSampleReadingData() {
        Response login = post("/api/auth/login", null, Map.of("username", "demo", "password", "demo1234"));
        assertThat(login.status()).as("demo 登录失败（演示数据初始化是否生效？）：" + login.body()).isEqualTo(200);
        String token = json(login).path("token").asText();
        JsonNode user = json(login).path("user");
        assertThat(user.path("username").asText()).isEqualTo("demo");
        assertThat(user.path("displayName").asText()).isNotBlank();

        Response listResponse = get("/api/books", token);
        assertThat(listResponse.status()).as(listResponse.body()).isEqualTo(200);
        JsonNode list = json(listResponse);
        assertThat(list).hasSize(8);
        for (int i = 0; i < SEEDS.size(); i++) {
            Seed seed = SEEDS.get(i);
            JsonNode actual = list.get(i);
            String where = "第 " + (i + 1) + " 本";
            assertThat(actual.path("id").asText()).as(where + " id").isNotBlank();
            assertThat(actual.path("title").asText()).as(where + " title").isEqualTo(seed.title());
            assertThat(actual.path("author").asText()).as(where + " author").isEqualTo(seed.author());
            assertThat(actual.path("category").asText()).as(where + " category").isEqualTo(seed.category());
            assertThat(actual.path("status").asText()).as(where + " status").isEqualTo(seed.status());
            assertThat(actual.path("palette").asText()).as(where + " palette").isEqualTo(seed.palette());
            assertThat(actual.path("note").asText()).as(where + " note").isEqualTo(seed.note());
            if (seed.rating() == null) {
                assertThat(actual.path("rating").isNull()).as(where + " rating").isTrue();
            } else {
                assertThat(actual.path("rating").asInt()).as(where + " rating").isEqualTo(seed.rating());
            }
            assertThat(actual.path("addedAt").asLong()).as(where + " addedAt").isPositive();
        }
        // 默认最近加入在最前：被讨厌的勇气；addedAt 严格降序
        assertThat(list.get(0).path("title").asText()).isEqualTo("被讨厌的勇气");
        assertThat(list.get(0).path("status").asText()).isEqualTo("reading");
        assertThat(list.get(0).path("palette").asText()).isEqualTo("forest");
        for (int i = 1; i < list.size(); i++) {
            assertThat(list.get(i - 1).path("addedAt").asLong()).isGreaterThan(list.get(i).path("addedAt").asLong());
        }

        // 状态统计：全部 8 / 想读 3 / 在读 2 / 已读 3
        assertThat(json(get("/api/books?status=want", token))).hasSize(3);
        assertThat(json(get("/api/books?status=reading", token))).hasSize(2);
        assertThat(json(get("/api/books?status=read", token))).hasSize(3);
        assertThat(titlesOf(get("/api/books?status=read", token))).containsExactly("献给阿尔吉侬的花束", "小王子", "局外人");
        assertThat(titlesOf(get("/api/books?status=reading", token))).containsExactly("被讨厌的勇气", "代码整洁之道");
        assertThat(titlesOf(get("/api/books?status=want", token))).containsExactly("人类简史", "也许你该找个人聊聊", "设计中的设计");
        // 其他排序也可用（不崩溃）
        assertThat(json(get("/api/books?sort=title", token))).hasSize(8);
        assertThat(json(get("/api/books?sort=rating", token))).hasSize(8);

        // 明确标注为示例的阅读进度与摘录（爱丽丝）
        JsonNode progress = json(get("/api/reader/progress", token));
        assertThat(progress).hasSize(1);
        assertThat(progress.get(0).path("ebookId").asText()).isEqualTo("alice");
        assertThat(progress.get(0).path("location").asText()).isNotBlank();
        assertThat(progress.get(0).path("percentage").decimalValue()).isGreaterThan(BigDecimal.ZERO);
        JsonNode notes = json(get("/api/reader/notes", token));
        assertThat(notes).hasSize(1);
        assertThat(notes.get(0).path("ebookId").asText()).isEqualTo("alice");
        assertThat(notes.get(0).path("excerpt").asText()).isNotBlank();
        assertThat(notes.get(0).path("comment").asText()).isNotBlank();
        JsonNode ebooks = json(get("/api/ebooks", token));
        assertThat(ebooks).hasSize(3);
        assertThat(ebooks.get(0).path("progress").isObject()).isTrue();
        assertThat(ebooks.get(1).path("progress").isNull()).isTrue();

        // demo 是真实落库的 BCrypt 账户，而不是硬编码登录分支
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT password_hash FROM users WHERE username = ?", "demo");
        assertThat(row.get("password_hash").toString()).startsWith("$2").isNotEqualTo("demo1234");
        assertError(post("/api/auth/login", null, Map.of("username", "demo", "password", "demo1235")), 401);
    }

    @Test
    void demoDataInitializationIsIdempotentAndNewUsersStillStartEmpty() throws Exception {
        Response login = post("/api/auth/login", null, Map.of("username", "demo", "password", "demo1234"));
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        String token = json(login).path("token").asText();

        int booksBefore = json(get("/api/books", token)).size();
        int notesBefore = json(get("/api/reader/notes", token)).size();
        int progressBefore = json(get("/api/reader/progress", token)).size();
        assertThat(booksBefore).isEqualTo(8);

        // 再次运行初始化器应整体跳过，不覆盖、不重复演示数据
        Object bean = applicationContext.getBean("demoDataInitializer");
        assertThat(bean).isInstanceOf(ApplicationRunner.class);
        ((ApplicationRunner) bean).run(new DefaultApplicationArguments(new String[0]));

        assertThat(json(get("/api/books", token))).hasSize(booksBefore);
        assertThat(json(get("/api/reader/notes", token))).hasSize(notesBefore);
        assertThat(json(get("/api/reader/progress", token))).hasSize(progressBefore);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(username) = 'demo'", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reader_books WHERE user_id = (SELECT id FROM users WHERE username = 'demo')", Integer.class))
                .isEqualTo(booksBefore);

        // 新注册用户即使存在 demo 数据也依然从空书架开始
        Registration fresh = registerFresh();
        assertThat(json(get("/api/books", fresh.token()))).isEmpty();
        assertThat(json(get("/api/reader/progress", fresh.token()))).isEmpty();
        assertThat(json(get("/api/reader/notes", fresh.token()))).isEmpty();
    }
}
