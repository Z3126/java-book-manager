package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 个人书架分页/排序/搜索/筛选下推的集成测试（H2）：
 * - 无 page/size：保持旧契约返回 JSON 数组；
 * - 带 page 或 size：返回 {items,page,size,total,totalPages} 信封；
 * - status/q/query/sort 全部在 SQL 中过滤、排序、计数；无效参数返回 400 JSON。
 */
class ShelfPaginationIntegrationTest extends ApiTestSupport {

    private String createWithAddedAt(String token, Map<String, Object> payload, long addedAt) {
        Response response = post("/api/books", token, payload);
        assertThat(response.status()).as(response.body()).isEqualTo(201);
        String id = json(response).path("id").asText();
        // 固定 added_at，避免同毫秒创建导致“最近加入”排序不稳定
        jdbcTemplate.update("UPDATE reader_books SET added_at = ? WHERE id = ?", addedAt, id);
        return id;
    }

    private List<String> titles(JsonNode items) {
        List<String> titles = new ArrayList<>();
        items.forEach(node -> titles.add(node.path("title").asText()));
        return titles;
    }

    private JsonNode page(String token, String pathAndQuery) {
        Response response = get(pathAndQuery, token);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return json(response);
    }

    @Test
    void legacyArrayWithoutPagingParamsAndEnvelopeWithPageOrSize() {
        Registration user = registerFresh();
        String token = user.token();
        for (int i = 0; i < 5; i++) {
            createWithAddedAt(token, book("分页书" + i, "作者", "文学", "want", null, "forest", ""), 10_000L + i);
        }

        // 兼容旧契约：不带 page/size 仍是数组，且内容与旧逻辑一致（recent 倒序）
        Response legacy = get("/api/books", token);
        assertThat(legacy.status()).isEqualTo(200);
        assertThat(json(legacy).isArray()).isTrue();
        assertThat(json(legacy)).hasSize(5);
        assertThat(titles(json(legacy))).containsExactly("分页书4", "分页书3", "分页书2", "分页书1", "分页书0");
        // 旧数组 + 旧参数 status/sort/query 依然工作
        assertThat(json(get("/api/books?status=want&sort=title", token))).hasSize(5);
        assertThat(titles(json(get("/api/books?query=分页书1", token)))).containsExactly("分页书1");

        // 只带 page：size 缺省 20
        JsonNode onlyPage = page(token, "/api/books?page=1");
        assertExactFields(onlyPage, "items", "page", "size", "total", "totalPages");
        assertThat(onlyPage.path("page").asInt()).isEqualTo(1);
        assertThat(onlyPage.path("size").asInt()).isEqualTo(20);
        assertThat(onlyPage.path("total").asLong()).isEqualTo(5L);
        assertThat(onlyPage.path("totalPages").asInt()).isEqualTo(1);
        assertThat(onlyPage.path("items")).hasSize(5);

        // 只带 size：page 缺省 1；信封字段类型正确
        JsonNode onlySize = page(token, "/api/books?size=2");
        assertExactFields(onlySize, "items", "page", "size", "total", "totalPages");
        assertThat(onlySize.path("page").asInt()).isEqualTo(1);
        assertThat(onlySize.path("size").asInt()).isEqualTo(2);
        assertThat(onlySize.path("total").asLong()).isEqualTo(5L);
        assertThat(onlySize.path("totalPages").asInt()).isEqualTo(3);
        assertThat(titles(onlySize.path("items"))).containsExactly("分页书4", "分页书3");
        // 单个条目字段与旧契约完全相同
        assertExactFields(onlySize.path("items").get(0), "id", "title", "author", "category", "status", "rating", "palette", "note", "addedAt", "version");

        JsonNode second = page(token, "/api/books?page=2&size=2");
        assertThat(titles(second.path("items"))).containsExactly("分页书2", "分页书1");
        JsonNode third = page(token, "/api/books?page=3&size=2");
        assertThat(titles(third.path("items"))).containsExactly("分页书0");
        JsonNode beyond = page(token, "/api/books?page=9&size=2");
        assertThat(beyond.path("items")).isEmpty();
        assertThat(beyond.path("page").asInt()).isEqualTo(9);
        assertThat(beyond.path("total").asLong()).isEqualTo(5L);
        assertThat(beyond.path("totalPages").asInt()).isEqualTo(3);
    }

    @Test
    void invalidPagingFilterAndSortParametersReturn400Json() {
        Registration user = registerFresh();
        String token = user.token();
        createWithAddedAt(token, book("校验用书", "作者", "文学", "read", 4, "sky", ""), 1_000L);

        // page / size 越界
        assertThat(assertFieldError(get("/api/books?page=1&size=0", token), "size").path("fields").path("size").asText()).isNotBlank();
        assertThat(assertFieldError(get("/api/books?page=1&size=101", token), "size").path("fields").path("size").asText()).isNotBlank();
        assertThat(assertFieldError(get("/api/books?page=1&size=-3", token), "size").path("fields").path("size").asText()).isNotBlank();
        assertThat(assertFieldError(get("/api/books?page=0&size=10", token), "page").path("fields").path("page").asText()).isNotBlank();
        assertThat(assertFieldError(get("/api/books?page=-1", token), "page").path("fields").path("page").asText()).isNotBlank();
        // 非数字参数（Spring 类型转换失败）同样 400 JSON 且标出字段
        assertFieldError(get("/api/books?page=abc", token), "page");
        assertFieldError(get("/api/books?size=2.5", token), "size");
        assertFieldError(get("/api/books?page=1&size=abc", token), "size");
        // 超大整数（int 溢出）也是 400 而不是 500
        assertFieldError(get("/api/books?page=1&size=99999999999", token), "size");
        // 排序/状态白名单与关键词长度
        assertFieldError(get("/api/books?page=1&sort=id", token), "sort");
        assertFieldError(get("/api/books?sort=" + q("title;DROP TABLE reader_books"), token), "sort");
        assertFieldError(get("/api/books?page=1&sort=" + q("title DESC, (SELECT 1)"), token), "sort");
        assertFieldError(get("/api/books?page=1&status=lost", token), "status");
        assertFieldError(get("/api/books?page=1&size=5&q=" + "长".repeat(41), token), "q");
        // 旧 query 参数同样有长度与词数上限（分页与旧数组两种模式）
        assertFieldError(get("/api/books?query=" + q("长".repeat(41)), token), "query");
        assertFieldError(get("/api/books?page=1&query=" + q("长".repeat(41)), token), "query");
        assertFieldError(get("/api/books?query=" + q("a b c d e f g h i"), token), "query");
        assertFieldError(get("/api/books?page=1&query=" + q("a b c d e f g h i"), token), "query");
        // 边界值合法：size=1 与 size=100 均可
        assertThat(get("/api/books?page=1&size=1&sort=recent", token).status()).isEqualTo(200);
        assertThat(get("/api/books?page=1&size=100&sort=rating", token).status()).isEqualTo(200);
        assertThat(get("/api/books?query=" + q("长".repeat(40)), token).status()).isEqualTo(200);
        assertThat(get("/api/books?page=1&query=" + q("a b c d e f g h"), token).status()).isEqualTo(200);
        // 一次请求多个字段非法时全部列出
        JsonNode multi = assertError(get("/api/books?page=0&size=999&sort=bad&status=bad", token), 400);
        assertThat(multi.path("fields").path("page").asText()).isNotBlank();
        assertThat(multi.path("fields").path("size").asText()).isNotBlank();
        assertThat(multi.path("fields").path("sort").asText()).isNotBlank();
        assertThat(multi.path("fields").path("status").asText()).isNotBlank();
        // 非法参数不改变数据
        assertThat(json(get("/api/books", token))).hasSize(1);
    }

    private void seedSearchBooks(String token) {
        createWithAddedAt(token, book("三体", "刘慈欣", "小说", "read", 5, "forest", "科幻长篇"), 4_000L);
        createWithAddedAt(token, book("三体Ⅱ", "刘慈欣", "小说", "reading", null, "blue", ""), 3_000L);
        createWithAddedAt(token, book("Santi Notes", "Liu", "其他", "read", 3, "sky", ""), 2_000L);
        createWithAddedAt(token, book("红楼梦", "曹雪芹", "文学", "want", null, "plum", "古典"), 1_000L);
    }

    @Test
    void searchStatusFilterAndTotalsAreComputedInSqlWithPrefixSemantics() {
        Registration user = registerFresh();
        String token = user.token();
        seedSearchBooks(token);

        // q=三：标题前缀命中两本；拼音键同样可被 ASCII 前缀命中（santi…）
        JsonNode han = page(token, "/api/books?page=1&size=10&q=" + q("三"));
        assertThat(han.path("total").asLong()).isEqualTo(2L);
        assertThat(han.path("totalPages").asInt()).isEqualTo(1);
        assertThat(titles(han.path("items"))).containsExactly("三体", "三体Ⅱ");

        JsonNode pinyin = page(token, "/api/books?page=1&size=10&q=santi");
        assertThat(pinyin.path("total").asLong()).as("拼音前缀命中三体与三体Ⅱ，以及英文标题 Santi Notes").isEqualTo(3L);
        assertThat(titles(pinyin.path("items"))).containsExactly("三体", "三体Ⅱ", "Santi Notes");
        // 大小写不敏感
        assertThat(page(token, "/api/books?page=1&size=10&q=SANTI").path("total").asLong()).isEqualTo(3L);

        // 作者前缀（中文与拼音）
        assertThat(titles(page(token, "/api/books?page=1&size=10&q=" + q("刘")).path("items"))).containsExactly("三体", "三体Ⅱ");
        assertThat(titles(page(token, "/api/books?page=1&size=10&q=liu").path("items"))).containsExactly("Santi Notes");

        // 前缀语义：匹配标题中间/结尾的字不再命中（不是包含搜索）
        assertThat(page(token, "/api/books?page=1&size=10&q=" + q("楼")).path("total").asLong()).isZero();
        JsonNode empty = page(token, "/api/books?page=1&size=10&q=" + q("楼"));
        assertThat(empty.path("items")).isEmpty();
        assertThat(empty.path("totalPages").asInt()).as("total=0 时 totalPages=0").isZero();

        // LIKE 通配符按字面量处理，不当成“匹配所有”
        assertThat(page(token, "/api/books?page=1&size=10&q=%25").path("total").asLong()).isZero();
        assertThat(page(token, "/api/books?page=1&size=10&q=_").path("total").asLong()).isZero();

        // status 筛选 + 分页 + 总数
        JsonNode read = page(token, "/api/books?status=read&page=1&size=1");
        assertThat(read.path("total").asLong()).isEqualTo(2L);
        assertThat(read.path("totalPages").asInt()).isEqualTo(2);
        assertThat(titles(read.path("items"))).containsExactly("三体");
        assertThat(titles(page(token, "/api/books?status=read&page=2&size=1").path("items"))).containsExactly("Santi Notes");
        JsonNode want = page(token, "/api/books?status=want&page=1&size=10");
        assertThat(want.path("total").asLong()).isEqualTo(1L);
        assertThat(titles(want.path("items"))).containsExactly("红楼梦");

        // q 与 status 组合（AND）
        JsonNode combined = page(token, "/api/books?q=" + q("三") + "&status=reading&page=1&size=10");
        assertThat(combined.path("total").asLong()).isEqualTo(1L);
        assertThat(titles(combined.path("items"))).containsExactly("三体Ⅱ");
        assertThat(page(token, "/api/books?q=santi&status=want&page=1&size=10").path("total").asLong()).isZero();

        // 分页模式下未传 q 但传旧 query：沿用旧的包含式多词 AND 语义（命中笔记/分类）
        JsonNode legacyQuery = page(token, "/api/books?page=1&size=10&query=" + q("科幻 长篇"));
        assertThat(legacyQuery.path("total").asLong()).isEqualTo(1L);
        assertThat(titles(legacyQuery.path("items"))).containsExactly("三体");
        // q 优先于 query
        JsonNode qWins = page(token, "/api/books?page=1&size=10&q=" + q("红") + "&query=" + q("科幻"));
        assertThat(titles(qWins.path("items"))).containsExactly("红楼梦");
    }

    @Test
    void titleSortUsesPinyinKeyAndRatingSortPutsUnratedLastInBothModes() {
        Registration user = registerFresh();
        String token = user.token();
        // 标题排序：拼音键顺序 aq… < hongloumeng < pythonbian… < pythonru… < santi
        createWithAddedAt(token, book("三体", "作者", "小说", "want", null, "forest", ""), 1_000L);
        createWithAddedAt(token, book("Python入门", "作者", "计算机", "want", null, "blue", ""), 2_000L);
        createWithAddedAt(token, book("阿Q正传", "作者", "文学", "want", null, "plum", ""), 3_000L);
        createWithAddedAt(token, book("Python编程", "作者", "计算机", "want", null, "sky", ""), 4_000L);
        createWithAddedAt(token, book("红楼梦", "作者", "文学", "want", null, "tomato", ""), 5_000L);

        List<String> expectedTitleOrder = List.of("阿Q正传", "红楼梦", "Python编程", "Python入门", "三体");
        // 分页标题排序：首页两本
        JsonNode titlePage1 = page(token, "/api/books?page=1&size=2&sort=title");
        assertThat(titles(titlePage1.path("items"))).containsExactly("阿Q正传", "红楼梦");
        JsonNode titlePage2 = page(token, "/api/books?page=2&size=2&sort=title");
        assertThat(titles(titlePage2.path("items"))).containsExactly("Python编程", "Python入门");
        JsonNode titlePage3 = page(token, "/api/books?page=3&size=2&sort=title");
        assertThat(titles(titlePage3.path("items"))).containsExactly("三体");
        // 旧数组模式（无 page/size）同样走 SQL 拼音键排序
        assertThat(titles(json(get("/api/books?sort=title", token)))).containsExactlyElementsOf(expectedTitleOrder);
        // 状态筛选 + 标题排序
        assertThat(titles(page(token, "/api/books?page=1&size=10&sort=title&status=want").path("items")))
                .containsExactlyElementsOf(expectedTitleOrder);

        // 修改书名后排序键同步更新（“三体” → “阿尔法” 应排到最前）
        String[] ids = new String[5];
        JsonNode all = json(get("/api/books?sort=title", token));
        for (JsonNode node : all) {
            ids[0] = node.path("id").asText();
            if (node.path("title").asText().equals("三体")) {
                String id = node.path("id").asText();
                assertThat(put("/api/books/" + id, token, Map.of("title", "阿尔法")).status()).isEqualTo(200);
            }
        }
        assertThat(titles(page(token, "/api/books?page=1&size=2&sort=title").path("items"))).containsExactly("阿尔法", "阿Q正传");

        // 评分排序：评分高在前；无评分（null）统一排最后，即使加入时间更晚
        Registration rater = registerFresh();
        String rtoken = rater.token();
        createWithAddedAt(rtoken, book("评3分", "作者", "文学", "read", 3, "forest", ""), 1_000L);
        createWithAddedAt(rtoken, book("评5分早", "作者", "文学", "read", 5, "forest", ""), 2_000L);
        createWithAddedAt(rtoken, book("评5分晚", "作者", "文学", "read", 5, "forest", ""), 3_000L);
        createWithAddedAt(rtoken, book("已读无评分", "作者", "文学", "read", null, "forest", ""), 4_000L);
        createWithAddedAt(rtoken, book("想读无评分", "作者", "文学", "want", null, "forest", ""), 5_000L);
        List<String> expectedRatingOrder = List.of("评5分晚", "评5分早", "评3分", "想读无评分", "已读无评分");
        assertThat(titles(page(rtoken, "/api/books?page=1&size=5&sort=rating").path("items"))).containsExactlyElementsOf(expectedRatingOrder);
        assertThat(titles(page(rtoken, "/api/books?page=2&size=2&sort=rating").path("items"))).containsExactly("评3分", "想读无评分");
        assertThat(titles(json(get("/api/books?sort=rating", rtoken)))).containsExactlyElementsOf(expectedRatingOrder);
        // 默认排序（recent 或省略）按加入时间倒序
        assertThat(titles(page(rtoken, "/api/books?page=1&size=10").path("items"))).containsExactlyElementsOf(
                List.of("想读无评分", "已读无评分", "评5分晚", "评5分早", "评3分"));
        assertThat(titles(page(rtoken, "/api/books?page=1&size=10&sort=recent").path("items")))
                .containsExactly("想读无评分", "已读无评分", "评5分晚", "评5分早", "评3分");
    }

    @Test
    void bulkInsertedShelfPaginatesAndFiltersWithRealCounts() {
        Registration user = registerFresh();
        long userId = user.userId();
        JdbcTemplate jdbc = jdbcTemplate;
        int rows = 3000;
        List<Object[]> batch = new ArrayList<>();
        long base = 1_700_000_000_000L;
        for (int i = 0; i < rows; i++) {
            String status = i % 3 == 0 ? "read" : (i % 3 == 1 ? "reading" : "want");
            Integer rating = "read".equals(status) ? (Integer) ((i % 5) + 1) : null;
            String title = "批量书" + String.format("%04d", i);
            String author = "作者" + (i % 10);
            batch.add(new Object[]{
                    "bulk-" + i, userId, title, "piliangshu" + String.format("%04d", i), title.toLowerCase(),
                    author, author.toLowerCase(), "文学", status, rating, "forest", "", base + i
            });
        }
        jdbc.batchUpdate("INSERT INTO reader_books (id, user_id, title, title_sort, title_lower, author, author_lower, "
                + "category, status, rating, palette, note, added_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", batch);

        JsonNode first = page(user.token(), "/api/books?page=1&size=20");
        assertThat(first.path("total").asLong()).isEqualTo(rows);
        assertThat(first.path("totalPages").asInt()).isEqualTo(150);
        assertThat(first.path("items")).hasSize(20);
        assertThat(titles(first.path("items")).get(0)).isEqualTo("批量书2999");
        assertThat(titles(first.path("items")).get(19)).isEqualTo("批量书2980");

        JsonNode last = page(user.token(), "/api/books?page=150&size=20");
        assertThat(last.path("items")).hasSize(20);
        assertThat(titles(last.path("items")).get(19)).isEqualTo("批量书0000");
        assertThat(page(user.token(), "/api/books?page=151&size=20").path("items")).isEmpty();

        // 状态筛选与总数（read 为 i%3==0 的 1000 条）
        JsonNode readPage = page(user.token(), "/api/books?status=read&page=3&size=50&sort=rating");
        assertThat(readPage.path("total").asLong()).isEqualTo(1000L);
        assertThat(readPage.path("totalPages").asInt()).isEqualTo(20);
        assertThat(readPage.path("items")).hasSize(50);
        // 标题前缀搜索 narrows（piliangshu 开头 + 后缀 12 的书籍；“批量书”仅作标题）
        JsonNode prefix = page(user.token(), "/api/books?q=批量书12&page=1&size=10");
        assertThat(prefix.path("total").asLong()).isEqualTo(100L); // 1200..1299 共 100 条（四位数补零）
        assertThat(prefix.path("items")).hasSize(10);
        assertThat(titles(prefix.path("items"))).allMatch(t -> t.startsWith("批量书12"));

        // 首页耗时仅作 H2 参考，不作为生产延迟结论
        for (int warm = 0; warm < 2; warm++) {
            get("/api/books?page=1&size=20&sort=title", user.token());
        }
        long best = Long.MAX_VALUE;
        long worst = 0;
        int rounds = 5;
        for (int i = 0; i < rounds; i++) {
            long start = System.nanoTime();
            Response timed = get("/api/books?page=1&size=20&sort=title", user.token());
            long ms = (System.nanoTime() - start) / 1_000_000L;
            assertThat(timed.status()).isEqualTo(200);
            best = Math.min(best, ms);
            worst = Math.max(worst, ms);
        }
        System.out.println("[pagination-benchmark][H2 only, 3000 rows] first page size=20: best=" + best + "ms worst=" + worst + "ms");
        assertThat(worst).as("仅作 H2 冒烟上限，防止退化为全表内存排序；不代表生产延迟").isLessThan(5_000L);
    }
}
