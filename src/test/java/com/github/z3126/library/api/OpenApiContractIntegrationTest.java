package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OpenAPI 契约测试：
 * 1) 提交的 docs/openapi.json 必须与实时 /v3/api-docs 完全一致（按键名递归排序后比较），且文本为稳定格式（键有序、2 空格缩进、LF、结尾换行）；
 * 2) spec 必须描述关键契约：书架两种响应形态（oneOf BookView[] / BookPage）、关键 DTO 字段、401/403/429 错误响应、公开与需认证操作；
 * 3) 实时响应体的字段集合必须与 spec 中对应 schema 的 properties 完全一致（登录、书架分页信封、logout-all、429 限流、403）。
 * 若 1) 失败：先 `mvn -B -DskipTests package`，再 `node scripts/export-openapi.mjs && node scripts/generate-api-docs.mjs`。
 */
class OpenApiContractIntegrationTest extends ApiTestSupport {

    private static final Path SPEC_FILE = Path.of("docs", "openapi.json");

    /** 递归按键名字典序排序对象；数组保持原顺序（与 scripts/export-openapi.mjs 的 canonicalize 相同语义）。 */
    private static JsonNode canonical(JsonNode node) {
        if (node.isObject()) {
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            names.sort(String::compareTo);
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            for (String name : names) {
                sorted.set(name, canonical(node.get(name)));
            }
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode array = JsonNodeFactory.instance.arrayNode();
            for (JsonNode item : node) {
                array.add(canonical(item));
            }
            return array;
        }
        return node;
    }

    private JsonNode committedSpec() throws Exception {
        assertThat(SPEC_FILE).as("docs/openapi.json 必须已提交").exists();
        return objectMapper.readTree(Files.readString(SPEC_FILE, StandardCharsets.UTF_8));
    }

    private static List<String> propertyNames(JsonNode schema) {
        List<String> names = new ArrayList<>();
        schema.path("properties").fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static List<String> fieldNames(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String asText(JsonNode node) {
        return node == null ? null : node.asText();
    }

    @Test
    void committedSpecMatchesLiveApiDocsAndIsStablyFormatted() throws Exception {
        Response live = get("/v3/api-docs", null);
        assertThat(live.status()).as("/v3/api-docs 必须可匿名读取：%s", live.body()).isEqualTo(200);
        JsonNode liveSpec = canonical(json(live));

        String text = Files.readString(SPEC_FILE, StandardCharsets.UTF_8);
        assertThat(text).as("docs/openapi.json 应为 LF 换行、结尾换行、2 空格缩进").doesNotContain("\r").endsWith("}\n");
        assertThat(text.split("\n")[1]).as("第二行应为 2 空格缩进的第一个键").startsWith("  \"");
        JsonNode committed = canonical(objectMapper.readTree(text));
        assertThat(committed)
                .as("docs/openapi.json 与实时 /v3/api-docs 不一致：请运行 `node scripts/export-openapi.mjs && node scripts/generate-api-docs.mjs` 重新生成")
                .isEqualTo(liveSpec);

        // 应用运行时输出的键顺序由 OpenAPI 模型类决定；提交文件的键顺序由导出脚本规范化，下面校验文件本身。
        assertThat(fieldNames(objectMapper.readTree(text))).isSorted();
        List<String> names = new ArrayList<>();
        liveSpec.path("components").path("schemas").fieldNames().forEachRemaining(names::add);
        assertThat(names).as("components.schemas 键应按字典序输出").isSorted();
    }

    @Test
    void specDocumentsKeyResponseShapesAndErrorContracts() throws Exception {
        JsonNode spec = committedSpec();

        // 公开与需认证操作
        assertThat(spec.path("paths").path("/api/auth/register").path("post").path("security")).isEmpty();
        assertThat(spec.path("paths").path("/api/auth/login").path("post").path("security")).isEmpty();
        assertThat(spec.path("paths").path("/api/ebooks").path("get").path("security")).isEmpty();
        assertThat(spec.path("paths").path("/api/health").path("get").path("security")).isEmpty();
        assertThat(spec.path("paths").path("/api/auth/logout-all").path("post").path("security")).hasSize(1);

        // GET /api/books：oneOf [BookView[], BookPage]，参数含 page/size/q/status/sort/query/X-Request-Id
        JsonNode booksGet = spec.path("paths").path("/api/books").path("get");
        JsonNode oneOf = booksGet.path("responses").path("200").path("content").path("application/json").path("schema").path("oneOf");
        assertThat(oneOf).hasSize(2);
        assertThat(asText(oneOf.get(0).path("type"))).isEqualTo("array");
        assertThat(asText(oneOf.get(0).path("items").path("$ref"))).isEqualTo("#/components/schemas/BookView");
        assertThat(asText(oneOf.get(1).path("$ref"))).isEqualTo("#/components/schemas/BookPage");
        List<String> paramNames = new ArrayList<>();
        booksGet.path("parameters").forEach(p -> paramNames.add(asText(p.path("name"))));
        assertThat(paramNames).contains("page", "size", "q", "query", "status", "sort", "X-Request-Id");
        assertThat(asText(booksGet.path("responses").path("400").path("content").path("application/json").path("schema").path("$ref")))
                .isEqualTo("#/components/schemas/ApiError");
        assertThat(asText(booksGet.path("responses").path("401").path("content").path("application/json").path("schema").path("$ref")))
                .isEqualTo("#/components/schemas/ApiError");

        // 迁移与功能相关的 schema 属性
        JsonNode schemas = spec.path("components").path("schemas");
        assertThat(asText(booksGet.path("summary"))).contains("分页");
        assertThat(spec.toString()).contains("前缀搜索");
        assertThat(asText(booksGet.path("description"))).contains("page").contains("size").contains("分页信封");
        assertThat(propertyNames(schemas.path("BookPage"))).containsExactlyInAnyOrder("items", "page", "size", "total", "totalPages");
        assertThat(asText(schemas.path("BookPage").path("properties").path("items").path("items").path("$ref")))
                .isEqualTo("#/components/schemas/BookView");
        assertThat(propertyNames(schemas.path("BookView")))
                .containsExactlyInAnyOrder("id", "title", "author", "category", "status", "rating", "palette", "note", "addedAt", "version");
        assertThat(propertyNames(schemas.path("UserView"))).containsExactlyInAnyOrder("id", "username", "displayName", "role");
        assertThat(propertyNames(schemas.path("AuthResponse"))).containsExactlyInAnyOrder("token", "expiresAt", "user");
        assertThat(propertyNames(schemas.path("LogoutAllResponse"))).containsExactlyInAnyOrder("revoked");
        assertThat(propertyNames(schemas.path("ApiError"))).containsExactlyInAnyOrder("error", "fields");

        // 429 限流响应：登录接口引用 RateLimitError，字段与实时 JSON 一致
        JsonNode login429 = spec.path("paths").path("/api/auth/login").path("post").path("responses").path("429");
        assertThat(asText(login429.path("content").path("application/json").path("schema").path("$ref")))
                .isEqualTo("#/components/schemas/RateLimitError");
        assertThat(propertyNames(schemas.path("RateLimitError")))
                .containsExactlyInAnyOrder("error", "retryAfter", "retryAfterSeconds", "retryAfterUnit");
        assertThat(login429.path("description").asText()).contains("Retry-After").contains("15 分钟").contains("5 次");
        JsonNode register429 = spec.path("paths").path("/api/auth/register").path("post").path("responses").path("429");
        assertThat(asText(register429.path("content").path("application/json").path("schema").path("$ref")))
                .isEqualTo("#/components/schemas/RateLimitError");
        assertThat(register429.path("description").asText()).contains("每小时 10 次").contains("请求过于频繁");
        assertThat(spec.path("paths").path("/api/auth/login").path("post").path("description").asText())
                .contains("TRUSTED_PROXIES").contains("60 次");
        assertThat(asText(schemas.path("RateLimitError").path("description")))
                .contains("请求过于频繁").contains("Retry-After");

        // D-10/D-13/P-04：仅 PUT 支持 If-Match，配额冲突 409，文案不再声称永远不信任转发头
        JsonNode putBook = spec.path("paths").path("/api/books/{id}").path("put");
        List<String> putParams = new ArrayList<>();
        putBook.path("parameters").forEach(p -> putParams.add(asText(p.path("name"))));
        assertThat(putParams).contains("If-Match");
        assertThat(putBook.path("responses").has("412")).isTrue();
        assertThat(putBook.path("responses").path("412").toString()).contains("ApiError");
        assertThat(spec.path("paths").path("/api/books").path("post").path("responses").has("409")).isTrue();
        assertThat(spec.path("paths").path("/api/reader/notes").path("post").path("responses").has("409")).isTrue();
        assertThat(spec.path("paths").path("/api/catalog/books").path("post").path("responses").has("409")).isTrue();
        assertThat(spec.path("paths").path("/api/catalog/books/{id}").path("put").path("responses").has("409")).isTrue();
        assertThat(spec.toString()).contains("TRUSTED_PROXIES").doesNotContain("不信任 X-Forwarded-For");
        JsonNode queryParam = null;
        for (JsonNode parameter : booksGet.path("parameters")) {
            if ("query".equals(asText(parameter.path("name")))) {
                queryParam = parameter;
            }
        }
        assertThat(queryParam).isNotNull();
        assertThat(queryParam.path("description").asText()).contains("40 字符").contains("8 个词");
        assertThat(queryParam.path("description").asText()).doesNotContain("不限");

        // 馆藏写操作：仅 admin，reader 403
        for (String method : List.of("post", "put", "delete")) {
            JsonNode op = spec.path("paths").path("/api/catalog/books" + ("post".equals(method) ? "" : "/{id}")).path(method);
            assertThat(asText(op.path("responses").path("403").path("content").path("application/json").path("schema").path("$ref")))
                    .as("%s 馆藏写操作需声明 403", method).isEqualTo("#/components/schemas/ApiError");
            assertThat(op.path("security")).hasSize(1);
        }
        assertThat(spec.path("paths").path("/api/catalog/books/{id}").path("get").path("responses").has("403")).isFalse();

        // logout-all 响应与说明
        JsonNode logoutAll = spec.path("paths").path("/api/auth/logout-all").path("post");
        assertThat(asText(logoutAll.path("responses").path("200").path("content").path("application/json").path("schema").path("$ref")))
                .isEqualTo("#/components/schemas/LogoutAllResponse");
        assertThat(logoutAll.path("description").asText()).contains("全部").contains("401");
    }

    @Test
    void liveResponsesCarryExactlyTheFieldsDeclaredInSpec() throws Exception {
        JsonNode schemas = committedSpec().path("components").path("schemas");

        // 注册 → 登录 → /me：AuthResponse / UserView 字段与 spec 一致，role 默认 reader
        Registration user = registerFresh();
        JsonNode registerBody = json(post("/api/auth/register", null,
                Map.of("username", uniqueUsername(), "password", DEFAULT_PASSWORD, "displayName", "契约注册")));
        assertThat(registerBody.path("user").path("role").asText()).isEqualTo("reader");
        assertExactFields(registerBody, propertyNames(schemas.path("AuthResponse")).toArray(String[]::new));
        Response login = post("/api/auth/login", null, Map.of("username", user.username(), "password", DEFAULT_PASSWORD));
        assertThat(login.status()).isEqualTo(200);
        JsonNode auth = json(login);
        assertExactFields(auth, propertyNames(schemas.path("AuthResponse")).toArray(String[]::new));
        assertExactFields(auth.path("user"), propertyNames(schemas.path("UserView")).toArray(String[]::new));
        assertThat(auth.path("user").path("role").asText()).isEqualTo("reader");
        String token = auth.path("token").asText();
        Response me = get("/api/auth/me", token);
        assertThat(me.status()).isEqualTo(200);
        assertExactFields(json(me), propertyNames(schemas.path("UserView")).toArray(String[]::new));

        // 书架：分页信封字段 = BookPage；旧数组元素字段 = BookView
        Response paged = get("/api/books?page=1&size=5", token);
        assertThat(paged.status()).isEqualTo(200);
        JsonNode page = json(paged);
        assertExactFields(page, propertyNames(schemas.path("BookPage")).toArray(String[]::new));
        assertThat(page.path("items").isArray()).isTrue();
        Response legacy = get("/api/books", token);
        assertThat(legacy.status()).isEqualTo(200);
        assertThat(json(legacy).isArray()).isTrue();

        // 普通 reader 写馆藏 → 403 且错误体与 ApiError 字段一致（fields 为 null 时省略）
        Response forbidden = post("/api/catalog/books", token,
                catalogBook("契约测试图书", "测试作者", "小说", uniqueIsbn13(), 10, 1));
        JsonNode error = assertError(forbidden, 403);
        assertThat(fieldNames(error)).containsExactly("error");

        // logout-all → {"revoked":1}，字段 = LogoutAllResponse；旧 token 立即 401
        Response logoutAll = post("/api/auth/logout-all", token, null);
        assertThat(logoutAll.status()).isEqualTo(200);
        assertExactFields(json(logoutAll), propertyNames(schemas.path("LogoutAllResponse")).toArray(String[]::new));
        assertThat(get("/api/auth/me", token).status()).isEqualTo(401);

        // 登录失败限流：临时账号 5 次错误后第 6 次 429，字段 = RateLimitError，Retry-After 为同一秒数
        String lockedUser = uniqueUsername();
        register(lockedUser, DEFAULT_PASSWORD, "限流契约");
        for (int i = 1; i <= 5; i++) {
            Response wrong = post("/api/auth/login", null, Map.of("username", lockedUser, "password", "Wrong!" + i));
            assertThat(wrong.status()).as("第 %d 次失败应为 401", i).isEqualTo(401);
        }
        Response limited = post("/api/auth/login", null, Map.of("username", lockedUser, "password", DEFAULT_PASSWORD));
        assertThat(limited.status()).isEqualTo(429);
        JsonNode limitBody = json(limited);
        assertExactFields(limitBody, propertyNames(schemas.path("RateLimitError")).toArray(String[]::new));
        assertThat(limitBody.path("retryAfterUnit").asText()).isEqualTo("seconds");
        assertThat(limited.header("Retry-After")).isEqualTo(limitBody.path("retryAfter").asText());
        assertThat(limitBody.path("retryAfter").asLong()).isPositive().isEqualTo(limitBody.path("retryAfterSeconds").asLong());
    }
}
