package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BooksApiIntegrationTest extends ApiTestSupport {

    private static final String[] BOOK_FIELDS = {"id", "title", "author", "category", "status", "rating", "palette", "note", "addedAt", "version"};

    private List<String> titlesOf(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        List<String> titles = new ArrayList<>();
        json(response).forEach(node -> titles.add(node.path("title").asText()));
        return titles;
    }

    @Test
    void shelfCrudPersistsTheContractShapeAndPreservesAddedAt() throws Exception {
        Registration user = registerFresh();
        long before = System.currentTimeMillis();
        Response created = post("/api/books", user.token(),
                book("被讨厌的勇气", "岸见一郎、古贺史健", "心理", "reading", null, "forest", "  课题分离  "));
        long after = System.currentTimeMillis();

        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode book = json(created);
        assertExactFields(book, BOOK_FIELDS);
        assertThat(book.path("id").isTextual()).as("个人图书 id 以字符串返回").isTrue();
        String id = book.path("id").asText();
        assertThat(id).isNotBlank();
        assertThat(book.path("title").asText()).isEqualTo("被讨厌的勇气");
        assertThat(book.path("author").asText()).isEqualTo("岸见一郎、古贺史健");
        assertThat(book.path("category").asText()).isEqualTo("心理");
        assertThat(book.path("status").asText()).isEqualTo("reading");
        assertThat(book.has("rating")).isTrue();
        assertThat(book.path("rating").isNull()).isTrue();
        assertThat(book.path("palette").asText()).isEqualTo("forest");
        assertThat(book.path("note").asText()).isEqualTo("课题分离");
        assertThat(book.path("addedAt").isNumber()).isTrue();
        assertThat(book.path("version").isIntegralNumber()).isTrue();
        assertThat(book.path("version").asLong()).isZero();
        long addedAt = book.path("addedAt").asLong();
        assertThat(addedAt).isBetween(before, after);

        Response list = get("/api/books", user.token());
        assertThat(list.status()).isEqualTo(200);
        assertThat(json(list).isArray()).isTrue();
        assertThat(json(list)).hasSize(1);
        assertThat(json(list).get(0)).isEqualTo(book);

        Thread.sleep(5);
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("status", "read");
        changes.put("rating", 5);
        changes.put("note", "读完，推荐");
        changes.put("palette", "mustard");
        Response updated = put("/api/books/" + id, user.token(), changes);
        assertThat(updated.status()).as(updated.body()).isEqualTo(200);
        JsonNode afterUpdate = json(updated);
        assertExactFields(afterUpdate, BOOK_FIELDS);
        assertThat(afterUpdate.path("id").asText()).isEqualTo(id);
        assertThat(afterUpdate.path("title").asText()).isEqualTo("被讨厌的勇气");
        assertThat(afterUpdate.path("author").asText()).isEqualTo("岸见一郎、古贺史健");
        assertThat(afterUpdate.path("category").asText()).isEqualTo("心理");
        assertThat(afterUpdate.path("status").asText()).isEqualTo("read");
        assertThat(afterUpdate.path("rating").asInt()).isEqualTo(5);
        assertThat(afterUpdate.path("palette").asText()).isEqualTo("mustard");
        assertThat(afterUpdate.path("note").asText()).isEqualTo("读完，推荐");
        assertThat(afterUpdate.path("addedAt").asLong()).isEqualTo(addedAt);
        assertThat(afterUpdate.path("version").asLong()).isEqualTo(1L);
        assertThat(json(get("/api/books", user.token())).get(0)).isEqualTo(afterUpdate);

        Response deleted = delete("/api/books/" + id, user.token());
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();
        assertThat(json(get("/api/books", user.token()))).isEmpty();
        assertError(delete("/api/books/" + id, user.token()), 404);
        assertError(put("/api/books/" + id, user.token(), Map.of("status", "read")), 404);
    }

    @Test
    void ratingOnlyAppliesToReadBooks() {
        Registration user = registerFresh();
        Response reading = post("/api/books", user.token(), book("在读带评分", "作者", "文学", "reading", 4, "blue", ""));
        assertThat(reading.status()).as(reading.body()).isEqualTo(201);
        assertThat(json(reading).path("rating").isNull()).as("非已读图书的评分应归一为 null").isTrue();
        String readingId = json(reading).path("id").asText();

        Response read = post("/api/books", user.token(), book("已读无评分", "作者", "文学", "read", null, "plum", ""));
        assertThat(read.status()).as(read.body()).isEqualTo(201);
        assertThat(json(read).path("rating").isNull()).isTrue();
        String readId = json(read).path("id").asText();

        JsonNode rated = json(put("/api/books/" + readId, user.token(), Map.of("rating", 5)));
        assertThat(rated.path("rating").asInt()).isEqualTo(5);

        JsonNode want = json(put("/api/books/" + readingId, user.token(), Map.of("status", "want", "rating", 3)));
        assertThat(want.path("status").asText()).isEqualTo("want");
        assertThat(want.path("rating").isNull()).as("改为想读后评分清除").isTrue();

        put("/api/books/" + readId, user.token(), Map.of("status", "read", "rating", 1));
        JsonNode backToReading = json(put("/api/books/" + readId, user.token(), Map.of("status", "reading", "rating", 5)));
        assertThat(backToReading.path("rating").isNull()).as("改为在读后即使请求里带 rating 也应清除").isTrue();

        put("/api/books/" + readId, user.token(), Map.of("status", "read", "rating", 3));
        JsonNode noteOnly = json(put("/api/books/" + readId, user.token(), Map.of("note", "只改笔记")));
        assertThat(noteOnly.path("rating").asInt()).as("仅改 note 不应清除已读评分").isEqualTo(3);
        assertThat(noteOnly.path("status").asText()).isEqualTo("read");

        JsonNode cleared = json(put("/api/books/" + readId, user.token(), mapWith("rating", null)));
        assertThat(cleared.path("rating").isNull()).as("已读图书可显式清空评分").isTrue();

        assertFieldError(put("/api/books/" + readId, user.token(), Map.of("rating", 0)), "rating");
        assertFieldError(put("/api/books/" + readId, user.token(), Map.of("rating", 6)), "rating");
    }

    @Test
    void createValidatesBookFieldsAndRejectsUnknownProperties() {
        Registration user = registerFresh();
        String token = user.token();
        assertFieldError(post("/api/books", token, book("", "作者", "文学", "read", 5, "forest", "")), "title");
        assertFieldError(post("/api/books", token, book("   ", "作者", "文学", "read", 5, "forest", "")), "title");
        assertFieldError(post("/api/books", token, book("题".repeat(61), "作者", "文学", "read", 5, "forest", "")), "title");
        assertFieldError(post("/api/books", token, book("书", "", "文学", "read", 5, "forest", "")), "author");
        assertFieldError(post("/api/books", token, book("书", "作".repeat(41), "文学", "read", 5, "forest", "")), "author");
        assertFieldError(post("/api/books", token, book("书", "作者", "科幻", "read", 5, "forest", "")), "category");
        assertFieldError(post("/api/books", token, book("书", "作者", "文学", "done", 5, "forest", "")), "status");
        assertFieldError(post("/api/books", token, book("书", "作者", "文学", "read", null, "red", "")), "palette");
        assertFieldError(post("/api/books", token, book("书", "作者", "文学", "read", 5, "forest", "记".repeat(121))), "note");
        assertFieldError(post("/api/books", token, book("书", "作者", "文学", "read", 6, "forest", "")), "rating");
        assertFieldError(post("/api/books", token, book("书", "作者", "文学", "read", 0, "forest", "")), "rating");

        Map<String, Object> noTitle = book("x", "作者", "文学", "read", null, "forest", "");
        noTitle.remove("title");
        assertFieldError(post("/api/books", token, noTitle), "title");
        Map<String, Object> noCategory = book("x", "作者", "文学", "read", null, "forest", "");
        noCategory.remove("category");
        assertFieldError(post("/api/books", token, noCategory), "category");

        Map<String, Object> extra = book("x", "作者", "文学", "read", null, "forest", "");
        extra.put("userId", 1);
        assertError(post("/api/books", token, extra), 400);
        Map<String, Object> floatRating = book("x", "作者", "文学", "read", null, "forest", "");
        floatRating.put("rating", 3.5);
        assertError(post("/api/books", token, floatRating), 400);

        assertThat(json(get("/api/books", token))).as("所有非法请求都不应入库").isEmpty();

        // 上界边界均合法
        Response ok = post("/api/books", token,
                book("题".repeat(60), "作".repeat(40), "文学", "read", 5, "forest", "记".repeat(120)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(201);
        JsonNode saved = json(ok);
        assertThat(saved.path("title").asText()).hasSize(60);
        assertThat(saved.path("author").asText()).hasSize(40);
        assertThat(saved.path("note").asText()).hasSize(120);
        assertThat(json(get("/api/books", token))).hasSize(1);
    }

    @Test
    void shelvesAreIsolatedPerUserAndForeignWritesReturn404() {
        Registration alice = registerFresh();
        Registration bob = registerFresh();
        String aliceBookId = createBook(alice.token(), book("爱丽丝的书", "作者甲", "文学", "reading", null, "sky", "私密笔记"));
        JsonNode original = json(get("/api/books", alice.token())).get(0);
        assertThat(json(get("/api/books", bob.token()))).isEmpty();

        assertError(put("/api/books/" + aliceBookId, bob.token(), Map.of("status", "read", "rating", 5, "note", "越权修改")), 404);
        assertError(delete("/api/books/" + aliceBookId, bob.token()), 404);

        JsonNode aliceList = json(get("/api/books", alice.token()));
        assertThat(aliceList).hasSize(1);
        assertThat(aliceList.get(0)).as("越权写请求不得改动数据").isEqualTo(original);
        assertThat(json(get("/api/books", bob.token()))).isEmpty();

        Response own = put("/api/books/" + aliceBookId, alice.token(), Map.of("note", "本人修改"));
        assertThat(own.status()).isEqualTo(200);
        assertThat(json(own).path("note").asText()).isEqualTo("本人修改");

        String bobBookId = createBook(bob.token(), book("爱丽丝的书", "作者甲", "文学", "reading", null, "sky", "私密笔记"));
        assertThat(bobBookId).isNotEqualTo(aliceBookId);
        assertThat(json(get("/api/books", bob.token()))).hasSize(1);
        assertThat(json(get("/api/books", alice.token()))).hasSize(1);
    }

    @Test
    void queryStatusAndSortParametersAreApplied() throws Exception {
        Registration user = registerFresh();
        String token = user.token();
        createBook(token, book("小王子", "安托万·德·圣-埃克苏佩里", "文学", "read", 4, "sky", "玫瑰与狐狸"));
        Thread.sleep(8);
        createBook(token, book("代码整洁之道", "Robert C. Martin", "计算机", "reading", null, "blue", "Clean Code 笔记"));
        Thread.sleep(8);
        createBook(token, book("人类简史", "尤瓦尔·赫拉利", "历史", "want", null, "mustard", "认知革命"));
        Thread.sleep(8);
        createBook(token, book("局外人", "阿尔贝·加缪", "文学", "read", 5, "plum", "荒诞 也许只是诚实"));

        // 默认 recent：addedAt 降序
        assertThat(titlesOf(get("/api/books", token))).containsExactly("局外人", "人类简史", "代码整洁之道", "小王子");
        assertThat(titlesOf(get("/api/books?sort=recent", token))).containsExactly("局外人", "人类简史", "代码整洁之道", "小王子");
        // 中文书名按拼音：代(dai) < 局(ju) < 人(ren) < 小(xiao)
        assertThat(titlesOf(get("/api/books?sort=title", token))).containsExactly("代码整洁之道", "局外人", "人类简史", "小王子");
        // rating：已读评分降序，未评分（非已读）排在最后并按最近加入
        assertThat(titlesOf(get("/api/books?sort=rating", token))).containsExactly("局外人", "小王子", "人类简史", "代码整洁之道");

        assertThat(titlesOf(get("/api/books?query=" + q("文学"), token))).containsExactly("局外人", "小王子");
        assertThat(titlesOf(get("/api/books?query=" + q("加缪"), token))).containsExactly("局外人");
        assertThat(titlesOf(get("/api/books?query=" + q("clean"), token))).containsExactly("代码整洁之道");
        assertThat(titlesOf(get("/api/books?query=" + q(" 玫瑰 "), token))).containsExactly("小王子");
        assertThat(titlesOf(get("/api/books?query=" + q("文学 荒诞"), token)))
                .as("多个关键词需同时命中（可分布在不同字段）").containsExactly("局外人");
        assertThat(titlesOf(get("/api/books?query=" + q("文学 小王"), token))).containsExactly("小王子");
        assertThat(titlesOf(get("/api/books?query=" + q("文学 不存在词"), token))).isEmpty();
        assertThat(titlesOf(get("/api/books?query=&status=&sort=recent", token))).hasSize(4);
        assertThat(titlesOf(get("/api/books?query=" + q("%"), token))).as("% 应按字面量匹配").isEmpty();
        assertThat(titlesOf(get("/api/books?query=" + q("_"), token))).as("_ 应按字面量匹配").isEmpty();
        assertThat(titlesOf(get("/api/books?query=" + q("clean") + "&status=read", token))).isEmpty();
        assertThat(titlesOf(get("/api/books?query=" + q("clean") + "&status=reading", token))).containsExactly("代码整洁之道");

        assertThat(titlesOf(get("/api/books?status=read", token))).containsExactly("局外人", "小王子");
        assertThat(titlesOf(get("/api/books?status=reading", token))).containsExactly("代码整洁之道");
        assertThat(titlesOf(get("/api/books?status=want", token))).containsExactly("人类简史");
        assertThat(titlesOf(get("/api/books?status=read&sort=title", token))).containsExactly("局外人", "小王子");
        assertThat(titlesOf(get("/api/books?query=" + q("文学") + "&sort=rating", token))).containsExactly("局外人", "小王子");

        assertFieldError(get("/api/books?status=done", token), "status");
        assertFieldError(get("/api/books?sort=author", token), "sort");

        // 排序与筛选不修改持久化数据
        assertThat(titlesOf(get("/api/books", token))).containsExactly("局外人", "人类简史", "代码整洁之道", "小王子");
        assertExactFields(json(get("/api/books", token)).get(0), BOOK_FIELDS);
    }

    @Test
    void partialUpdateKeepsUnsentFieldsAndRejectsInvalidOrUnknownValues() {
        Registration user = registerFresh();
        String id = createBook(user.token(), book("小王子", "圣-埃克苏佩里", "文学", "read", 5, "sky", "初版笔记"));
        JsonNode before = json(get("/api/books", user.token())).get(0);

        Response response = put("/api/books/" + id, user.token(), Map.of("note", "只改笔记"));
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        JsonNode after = json(response);
        assertExactFields(after, BOOK_FIELDS);
        assertThat(after.path("note").asText()).isEqualTo("只改笔记");
        assertThat(after.path("title").asText()).isEqualTo(before.path("title").asText());
        assertThat(after.path("author").asText()).isEqualTo(before.path("author").asText());
        assertThat(after.path("category").asText()).isEqualTo(before.path("category").asText());
        assertThat(after.path("status").asText()).isEqualTo(before.path("status").asText());
        assertThat(after.path("rating").asInt()).isEqualTo(before.path("rating").asInt());
        assertThat(after.path("palette").asText()).isEqualTo(before.path("palette").asText());
        assertThat(after.path("addedAt").asLong()).isEqualTo(before.path("addedAt").asLong());

        assertThat(json(put("/api/books/" + id, user.token(), Map.of()))).as("{} 应原样返回").isEqualTo(after);
        assertThat(json(put("/api/books/" + id, user.token(), mapWith("note", null))).path("note").asText()).isEmpty();

        assertFieldError(put("/api/books/" + id, user.token(), mapWith("title", null)), "title");
        assertFieldError(put("/api/books/" + id, user.token(), mapWith("status", null)), "status");
        assertFieldError(put("/api/books/" + id, user.token(), Map.of("status", "done")), "status");
        assertFieldError(put("/api/books/" + id, user.token(), Map.of("palette", "orange")), "palette");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("note", "这次不应被保存");
        extra.put("addedAt", 1);
        assertError(put("/api/books/" + id, user.token(), extra), 400);

        JsonNode current = json(get("/api/books", user.token())).get(0);
        assertThat(current.path("title").asText()).isEqualTo("小王子");
        assertThat(current.path("note").asText()).as("失败的更新不得产生部分写入").isEmpty();
        assertThat(current.path("addedAt").asLong()).isEqualTo(before.path("addedAt").asLong());
    }

    @Test
    void ifMatchPreventsStaleOverwriteAndInvalidIfMatchIsRejected() {
        Registration user = registerFresh();
        Response created = post("/api/books", user.token(),
                book("并发控制", "作者", "文学", "reading", null, "forest", "初版"));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created).path("id").asText();
        assertThat(json(created).path("version").asLong()).isZero();

        Response first = call("PUT", "/api/books/" + id, user.token(),
                Map.of("note", "第一次修改"), Map.of("If-Match", "\"0\""));
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        assertThat(json(first).path("version").asLong()).isEqualTo(1L);
        assertThat(first.header("ETag")).isEqualTo("\"1\"");
        assertThat(json(first).path("note").asText()).isEqualTo("第一次修改");

        Response stale = call("PUT", "/api/books/" + id, user.token(),
                Map.of("note", "基于旧版本的修改"), Map.of("If-Match", "\"0\""));
        assertError(stale, 412);
        JsonNode unchanged = json(get("/api/books", user.token())).get(0);
        assertThat(unchanged.path("note").asText()).as("412 不得写入").isEqualTo("第一次修改");
        assertThat(unchanged.path("version").asLong()).isEqualTo(1L);

        Response invalid = call("PUT", "/api/books/" + id, user.token(),
                Map.of("note", "非法版本头"), Map.of("If-Match", "not-a-version"));
        assertError(invalid, 400);
        assertThat(json(get("/api/books", user.token())).get(0).path("note").asText()).isEqualTo("第一次修改");

        // 不带 If-Match 的旧客户端仍可更新（服务端使用读取到的版本做比较并递增）。
        Response legacy = put("/api/books/" + id, user.token(), Map.of("note", "兼容旧客户端"));
        assertThat(legacy.status()).as(legacy.body()).isEqualTo(200);
        assertThat(json(legacy).path("version").asLong()).isEqualTo(2L);
    }
}
