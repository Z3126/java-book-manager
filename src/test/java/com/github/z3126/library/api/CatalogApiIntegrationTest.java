package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CatalogApiIntegrationTest extends ApiTestSupport {

    private static final String[] CATALOG_FIELDS = {"id", "title", "author", "category", "isbn", "price", "stock"};

    private boolean listContainsId(Response response, long id) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        for (JsonNode node : json(response)) {
            if (node.path("id").asLong() == id) {
                return true;
            }
        }
        return false;
    }

    @Test
    void catalogCrudNormalizesIsbnAndPersistsInventory() {
        // 馆藏写操作仅 admin：测试用普通注册用户提升为 admin，覆盖完整 CRUD 业务行为。
        Registration user = registerAdmin();
        Response created = post("/api/catalog/books", user.token(),
                catalogBook("  三体  ", " 刘慈欣 ", " 科幻 ", "978-7-5366-9293-0", 23, 12));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode book = json(created);
        assertExactFields(book, CATALOG_FIELDS);
        assertThat(book.path("id").isNumber()).isTrue();
        long id = book.path("id").asLong();
        assertThat(id).isPositive();
        assertThat(book.path("title").asText()).isEqualTo("三体");
        assertThat(book.path("author").asText()).isEqualTo("刘慈欣");
        assertThat(book.path("category").asText()).isEqualTo("科幻");
        assertThat(book.path("isbn").asText()).isEqualTo("9787536692930");
        assertThat(book.path("price").decimalValue()).isEqualByComparingTo("23.00");
        assertThat(book.path("stock").asInt()).isEqualTo(12);

        Response got = get("/api/catalog/books/" + id, user.token());
        assertThat(got.status()).as(got.body()).isEqualTo(200);
        assertThat(json(got)).isEqualTo(book);
        assertThat(listContainsId(get("/api/catalog/books", user.token()), id)).isTrue();

        Response updated = put("/api/catalog/books/" + id, user.token(), Map.of("price", 28.5, "stock", 0));
        assertThat(updated.status()).as(updated.body()).isEqualTo(200);
        JsonNode after = json(updated);
        assertExactFields(after, CATALOG_FIELDS);
        assertThat(after.path("id").asLong()).isEqualTo(id);
        assertThat(after.path("title").asText()).isEqualTo("三体");
        assertThat(after.path("author").asText()).isEqualTo("刘慈欣");
        assertThat(after.path("category").asText()).isEqualTo("科幻");
        assertThat(after.path("isbn").asText()).isEqualTo("9787536692930");
        assertThat(after.path("price").decimalValue()).isEqualByComparingTo("28.50");
        assertThat(after.path("stock").asInt()).isZero();
        assertThat(json(get("/api/catalog/books/" + id, user.token()))).isEqualTo(after);

        assertError(get("/api/catalog/books/999999999", user.token()), 404);
        assertError(put("/api/catalog/books/999999999", user.token(), Map.of("stock", 1)), 404);
        assertError(delete("/api/catalog/books/999999999", user.token()), 404);

        Response deleted = delete("/api/catalog/books/" + id, user.token());
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();
        assertError(get("/api/catalog/books/" + id, user.token()), 404);
        assertError(delete("/api/catalog/books/" + id, user.token()), 404);
        assertThat(listContainsId(get("/api/catalog/books", user.token()), id)).isFalse();
    }

    @Test
    void catalogAllowsMultipleBooksWithoutIsbnAndDefaultsBlankCategory() {
        Registration user = registerAdmin();
        Response first = post("/api/catalog/books", user.token(), catalogBook("无 ISBN 一号", "作者", "", null, 0, 0));
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        assertThat(json(first).path("isbn").isNull()).isTrue();
        assertThat(json(first).path("category").asText()).isEqualTo("其他");
        assertThat(json(first).path("price").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(json(first).path("stock").asInt()).isZero();

        Response second = post("/api/catalog/books", user.token(), catalogBook("无 ISBN 二号", "作者", "其他", "   ", 12.3, 1));
        assertThat(second.status()).as(second.body()).isEqualTo(201);
        assertThat(json(second).path("isbn").isNull()).isTrue();
        assertThat(json(second).path("price").decimalValue()).isEqualByComparingTo("12.30");
        long id = json(second).path("id").asLong();

        // 更新时把 isbn 置为空白等价于清空为 null，不触发唯一约束
        JsonNode cleared = json(put("/api/catalog/books/" + id, user.token(), mapWith("isbn", "  ")));
        assertThat(cleared.path("isbn").isNull()).isTrue();
        assertThat(cleared.path("title").asText()).isEqualTo("无 ISBN 二号");
        assertThat(cleared.path("stock").asInt()).isEqualTo(1);
        assertThat(cleared.path("price").decimalValue()).isEqualByComparingTo("12.30");
    }

    @Test
    void duplicateIsbnIsRejectedWith409OnCreateAndUpdate() {
        Registration user = registerAdmin();
        String isbn = uniqueIsbn13();
        Response first = post("/api/catalog/books", user.token(), catalogBook("原始馆藏", "作者甲", "计算机", isbn, 10, 1));
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        long firstId = json(first).path("id").asLong();

        String hyphenated = isbn.substring(0, 3) + "-" + isbn.substring(3, 4) + "-" + isbn.substring(4);
        JsonNode duplicate = assertError(post("/api/catalog/books", user.token(),
                catalogBook("重复馆藏", "作者乙", "计算机", hyphenated, 12, 2)), 409);
        assertThat(duplicate.path("error").asText()).contains("ISBN");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books WHERE isbn = ?", Integer.class, isbn)).isEqualTo(1);

        Response second = post("/api/catalog/books", user.token(),
                catalogBook("十位 ISBN 馆藏", "作者丙", "文学", " 0-8044-2957-x ", 33, 4));
        assertThat(second.status()).as(second.body()).isEqualTo(201);
        assertThat(json(second).path("isbn").asText()).isEqualTo("080442957X");
        long secondId = json(second).path("id").asLong();

        JsonNode conflict = assertError(put("/api/catalog/books/" + secondId, user.token(), Map.of("isbn", isbn)), 409);
        assertThat(conflict.path("error").asText()).contains("ISBN");
        JsonNode unchanged = json(get("/api/catalog/books/" + secondId, user.token()));
        assertThat(unchanged.path("isbn").asText()).isEqualTo("080442957X");
        assertThat(unchanged.path("title").asText()).isEqualTo("十位 ISBN 馆藏");

        // 更新自己时沿用自身 ISBN（即使写法不同）不算重复
        Response self = put("/api/catalog/books/" + firstId, user.token(),
                Map.of("isbn", hyphenated, "title", "原始馆藏（修订）"));
        assertThat(self.status()).as(self.body()).isEqualTo(200);
        assertThat(json(self).path("isbn").asText()).isEqualTo(isbn);
        assertThat(json(self).path("title").asText()).isEqualTo("原始馆藏（修订）");

        // 唯一性由数据库约束兜底，而不只是应用层预检查
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO books (title, author, category, isbn, price, stock) VALUES (?, ?, ?, ?, ?, ?)",
                "绕过接口", "作者", "其他", isbn, new BigDecimal("1.00"), 1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void catalogValidatesFieldsInventoryAndRejectsUnknownProperties() {
        Registration user = registerAdmin();
        String token = user.token();
        String isbn = uniqueIsbn13();

        assertFieldError(post("/api/catalog/books", token, catalogBook("", "作者", "文学", isbn, 10, 1)), "title");
        assertFieldError(post("/api/catalog/books", token, catalogBook("题".repeat(101), "作者", "文学", isbn, 10, 1)), "title");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "", "文学", isbn, 10, 1)), "author");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作".repeat(61), "文学", isbn, 10, 1)), "author");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "类".repeat(31), isbn, 10, 1)), "category");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", "12345", 10, 1)), "isbn");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", "978753669293X", 10, 1)), "isbn");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", "97875366929301", 10, 1)), "isbn");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", isbn, -1, 1)), "price");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", isbn, 1000000, 1)), "price");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", isbn, new BigDecimal("12.345"), 1)), "price");
        assertFieldError(post("/api/catalog/books", token, catalogBook("书", "作者", "文学", isbn, 10, -1)), "stock");

        Map<String, Object> noPrice = catalogBook("书", "作者", "文学", isbn, 10, 1);
        noPrice.remove("price");
        assertFieldError(post("/api/catalog/books", token, noPrice), "price");
        Map<String, Object> noStock = catalogBook("书", "作者", "文学", isbn, 10, 1);
        noStock.remove("stock");
        assertFieldError(post("/api/catalog/books", token, noStock), "stock");

        Map<String, Object> extra = catalogBook("书", "作者", "文学", isbn, 10, 1);
        extra.put("note", "馆藏不允许个人书架字段");
        assertError(post("/api/catalog/books", token, extra), 400);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books WHERE isbn = ?", Integer.class, isbn))
                .as("所有非法请求都不应入库").isZero();

        Response max = post("/api/catalog/books", token,
                catalogBook("价格上限", "作者", "其他", null, new BigDecimal("999999.99"), 1));
        assertThat(max.status()).as(max.body()).isEqualTo(201);
        long id = json(max).path("id").asLong();

        assertFieldError(put("/api/catalog/books/" + id, token, Map.of("stock", -5)), "stock");
        assertFieldError(put("/api/catalog/books/" + id, token, Map.of("price", -0.01)), "price");
        assertFieldError(put("/api/catalog/books/" + id, token, Map.of("title", "  ")), "title");
        assertFieldError(put("/api/catalog/books/" + id, token, Map.of("category", "类".repeat(31))), "category");
        assertFieldError(put("/api/catalog/books/" + id, token, Map.of("isbn", "abc")), "isbn");
        assertError(put("/api/catalog/books/" + id, token, Map.of("userId", 2)), 400);

        JsonNode intact = json(get("/api/catalog/books/" + id, token));
        assertThat(intact.path("title").asText()).isEqualTo("价格上限");
        assertThat(intact.path("price").decimalValue()).isEqualByComparingTo("999999.99");
        assertThat(intact.path("stock").asInt()).isEqualTo(1);
    }

    @Test
    void catalogInventoryIsSeparateFromPersonalShelvesAndRequiresAuthentication() {
        Registration alice = registerAdmin();
        // bob 同为 admin，用于验证馆藏的 ISBN 唯一性跨用户生效；普通读者被拒的场景见 catalogWritesRequireAdminRole。
        Registration bob = registerAdmin();
        String isbn = uniqueIsbn13();
        Response created = post("/api/catalog/books", alice.token(),
                catalogBook("馆藏独立的书", "馆藏作者", "文学", isbn, 45.6, 3));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        long catalogId = json(created).path("id").asLong();

        assertThat(json(get("/api/books", alice.token()))).as("写馆藏不应改变个人书架").isEmpty();

        String shelfId = createBook(alice.token(), book("个人书架的书", "个人作者", "文学", "want", null, "forest", ""));
        boolean catalogContainsShelf = false;
        for (JsonNode node : json(get("/api/catalog/books", alice.token()))) {
            if (node.path("title").asText().equals("个人书架的书")) {
                catalogContainsShelf = true;
            }
        }
        assertThat(catalogContainsShelf).as("个人书架条目不应出现在馆藏").isFalse();
        assertThat(json(get("/api/books", alice.token()))).hasSize(1);

        assertThat(delete("/api/books/" + shelfId, alice.token()).status()).isEqualTo(204);
        assertThat(get("/api/catalog/books/" + catalogId, alice.token()).status()).as("删除个人条目不影响馆藏").isEqualTo(200);

        // 馆藏是认证用户共享的目录；ISBN 唯一性跨用户生效
        assertThat(get("/api/catalog/books/" + catalogId, bob.token()).status()).isEqualTo(200);
        assertError(post("/api/catalog/books", bob.token(),
                catalogBook("跨用户重复 ISBN", "作者", "文学", isbn, 10, 1)), 409);

        assertError(get("/api/catalog/books", null), 401);
        assertError(post("/api/catalog/books", null,
                catalogBook("匿名的馆藏", "作者", "文学", uniqueIsbn13(), 1, 1)), 401);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books WHERE title = ?", Integer.class, "匿名的馆藏")).isZero();
    }

    @Test
    void catalogWritesRequireAdminRoleAndReadersStayForbidden() {
        Registration reader = registerFresh();
        assertThat(json(get("/api/auth/me", reader.token())).path("role").asText()).isEqualTo("reader");

        // 普通读者（默认 role=reader）：写馆藏一律 403，即使请求体/路径本身非法也不会先执行业务校验。
        String isbn = uniqueIsbn13();
        JsonNode deniedCreate = assertError(post("/api/catalog/books", reader.token(),
                catalogBook("读者越权新增", "作者", "文学", isbn, 10, 1)), 403);
        assertThat(deniedCreate.path("error").asText()).isNotBlank();
        assertError(put("/api/catalog/books/1", reader.token(), Map.of("stock", 1)), 403);
        assertError(delete("/api/catalog/books/1", reader.token()), 403);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books WHERE isbn = ?", Integer.class, isbn)).isZero();

        // 读者仍可读取共享馆藏与个人书架。
        assertThat(get("/api/catalog/books", reader.token()).status()).isEqualTo(200);
        assertThat(get("/api/books", reader.token()).status()).isEqualTo(200);

        // 提升为 admin 后同一令牌立即获得写权限（角色每次请求从数据库读取）。
        promoteToAdmin(reader.userId());
        assertThat(json(get("/api/auth/me", reader.token())).path("role").asText()).isEqualTo("admin");
        Response created = post("/api/catalog/books", reader.token(),
                catalogBook("管理员新增", "作者", "文学", isbn, 10, 1));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        long id = json(created).path("id").asLong();
        assertThat(put("/api/catalog/books/" + id, reader.token(), Map.of("stock", 7)).status()).isEqualTo(200);
        assertThat(delete("/api/catalog/books/" + id, reader.token()).status()).isEqualTo(204);
    }

    @Test
    void demoAccountIsAdminAndCanWriteCatalog() {
        Response login = post("/api/auth/login", null, Map.of("username", "demo", "password", "demo1234"));
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        JsonNode body = json(login);
        assertThat(body.path("user").path("role").asText()).as("演示账户仅通过 demo 初始化器创建为 admin").isEqualTo("admin");
        String token = body.path("token").asText();
        String isbn = uniqueIsbn13();
        Response created = post("/api/catalog/books", token, catalogBook("演示管理员新增", "作者", "其他", isbn, 1, 1));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        long id = json(created).path("id").asLong();
        assertThat(put("/api/catalog/books/" + id, token, Map.of("stock", 2)).status()).isEqualTo(200);
        assertThat(delete("/api/catalog/books/" + id, token).status()).isEqualTo(204);
    }
}
