package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.z3126.library.config.ApiCorsFilter;
import com.github.z3126.library.config.RequestIdFilter;
import com.github.z3126.library.config.SecurityHeadersFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityAndCorsIntegrationTest extends ApiTestSupport {

    @Autowired
    private RequestIdFilter requestIdFilter;

    @Autowired
    private SecurityHeadersFilter securityHeadersFilter;

    @Autowired
    private ApiCorsFilter apiCorsFilter;

    @Autowired
    private Environment environment;

    private static final List<String> ALLOWED_ORIGINS = List.of(
            "http://localhost:5173",
            "http://localhost:3000",
            "http://localhost",
            "http://localhost:8080",
            "http://127.0.0.1:5500",
            "http://127.0.0.1:8080",
            "http://127.0.0.1",
            "https://z3126.github.io"
    );

    private static final List<String> REJECTED_ORIGINS = List.of(
            "https://evil.example",
            "http://localhost.evil.example",
            "http://127.0.0.1.evil.example",
            "http://evil-localhost:3000",
            "http://localhost:3000.evil.example",
            "https://z3126.github.io.evil.example",
            "https://sub.z3126.github.io",
            "https://localhost:3000",
            "ftp://localhost:3000",
            "null"
    );

    private Response send(String method, String path, String token, String body, Map<String, String> headers) {
        try {
            String url = "http://localhost:" + port + path;
            if ("GET".equals(method) && headers.containsKey("Origin")) {
                url += (path.contains("?") ? "&" : "?") + "__cors_buster=" + System.nanoTime();
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            headers.forEach(builder::header);
            if (body != null) {
                if (headers.keySet().stream().noneMatch(key -> key.equalsIgnoreCase("Content-Type"))) {
                    builder.header("Content-Type", "application/json");
                }
                builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void assertCorsAllowed(Response response, String origin) {
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin"))
                .as("Access-Control-Allow-Origin 应精确回显 " + origin + "，实际 body=" + response.body())
                .contains(origin);
        assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).as("Bearer 方案不应允许携带凭证").isEmpty();
        assertCorsVary(response);
    }

    private static void assertCorsVary(Response response) {
        Optional<String> vary = response.headers().firstValue("Vary");
        assertThat(vary).as("应带 Vary: Origin").isPresent();
        assertThat(vary.get()).containsIgnoringCase("Origin");
    }

    private void assertCorsRejected(Response response, String origin) {
        assertThat(response.status()).as("Origin " + origin + " 应被拒绝，body=" + response.body()).isEqualTo(403);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin"))
                .as("被拒绝的 Origin 不得收到 ACAO").isEmpty();
        assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).contains("application/json"));
        String error = json(response).path("error").asText();
        assertThat(error).isNotBlank();
        assertThat(error).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @Test
    void protectedEndpointsRequireABearerTokenWhileHealthAndEbooksStayPublic() {
        Response health = get("/api/health", null);
        assertThat(health.status()).as(health.body()).isEqualTo(200);
        assertThat(json(health).path("status").asText()).isEqualTo("ok");

        Response ebooks = get("/api/ebooks", null);
        assertThat(ebooks.status()).as(ebooks.body()).isEqualTo(200);
        assertThat(json(ebooks)).hasSize(3);

        List<String[]> protectedGets = List.of(
                new String[]{"/api/auth/me", "GET"},
                new String[]{"/api/books", "GET"},
                new String[]{"/api/reader/progress", "GET"},
                new String[]{"/api/reader/notes", "GET"},
                new String[]{"/api/catalog/books", "GET"},
                new String[]{"/api/catalog/books/1", "GET"},
                new String[]{"/api/books/1", "GET"},
                new String[]{"/api/reader/notes/1", "GET"}
        );
        for (String[] endpoint : protectedGets) {
            Response anonymous = send(endpoint[1], endpoint[0], null, null, Map.of());
            assertError(anonymous, 401);
            assertThat(anonymous.headers().firstValue("WWW-Authenticate")).as("Bearer challenge 提示").isPresent();
            assertThat(anonymous.headers().firstValue("WWW-Authenticate").get()).containsIgnoringCase("Bearer");
        }

        // 写操作同样先经过鉴权（不是先校验再报 400）
        assertError(post("/api/books", null, Map.of("title", "x")), 401);
        assertError(put("/api/books/1", null, Map.of("title", "x")), 401);
        assertError(delete("/api/books/1", null), 401);
        assertError(post("/api/catalog/books", null, Map.of()), 401);
        assertError(put("/api/catalog/books/1", null, Map.of()), 401);
        assertError(delete("/api/catalog/books/1", null), 401);
        assertError(put("/api/reader/progress/alice", null, Map.of("percentage", 10)), 401);
        assertError(post("/api/reader/notes", null, Map.of("ebookId", "alice", "excerpt", "x")), 401);
        assertError(put("/api/reader/notes/1", null, Map.of("comment", "x")), 401);
        assertError(delete("/api/reader/notes/1", null), 401);

        // 各种不合规的 Authorization 头都按未认证处理
        List<String> badHeaders = List.of(
                "Bearer",
                "Bearer ",
                "Basic ZGVtbzpkZW1vMTIzNA==",
                "Token abcdef",
                "Bearer not-a-real-token-0123456789abcdef",
                "bearer",
                "  Bearer   "
        );
        for (String header : badHeaders) {
            Response response = send("GET", "/api/books", null, null, Map.of("Authorization", header));
            assertError(response, 401);
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        }

        // 401 响应不能看起来像成功：不返回书单内容，键只有 error
        Response anonymous = get("/api/books", null);
        JsonNode error = json(anonymous);
        assertThat(error.path("error").asText()).isNotBlank();
        assertThat(error.has("token")).isFalse();
        assertThat(error.has("user")).isFalse();

        String token = registerFresh().token();
        Response bareToken = send("GET", "/api/books", null, null, Map.of("Authorization", token));
        assertError(bareToken, 401);
        Response ok = send("GET", "/api/books", null, null, Map.of("Authorization", "Bearer " + token));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        assertThat(json(ok)).isEmpty();
    }

    @Test
    void unknownRoutesUnsupportedMethodsAndMalformedBodiesUseTheJsonErrorShape() {
        assertError(get("/api/does-not-exist", null), 401);
        assertError(post("/api/unknown/path", null, Map.of()), 401);
        assertError(get("/api/books/abc", null), 401);

        String token = registerFresh().token();

        Response unknown = get("/api/does-not-exist", token);
        assertError(unknown, 404);
        Response unknownPost = post("/api/books/123/unknown", token, Map.of("x", 1));
        assertError(unknownPost, 404);
        Response unknownGet = get("/api/not-a-real-resource?x=1", token);
        assertError(unknownGet, 404);

        // 方法不支持：405 + Allow 头 + 统一 JSON
        Response patchHealth = send("PATCH", "/api/health", token, null, Map.of());
        assertError(patchHealth, 405);
        assertThat(patchHealth.headers().firstValue("Allow")).isPresent();
        Response deleteHealth = delete("/api/health", token);
        assertError(deleteHealth, 405);
        Response postHealth = post("/api/health", token, Map.of());
        assertError(postHealth, 405);
        Response postCollectionItem = post("/api/books/1", token, Map.of());
        assertError(postCollectionItem, 405);

        // 请求体不是合法 JSON
        Response malformed = send("POST", "/api/books", token, "{\"title\": ", Map.of());
        assertError(malformed, 400);
        Response trailing = send("POST", "/api/books", token, "{\"title\":\"a\"} trailing", Map.of());
        assertError(trailing, 400);
        Response notJson = send("POST", "/api/books", token, "title=abc", Map.of("Content-Type", "application/json"));
        assertError(notJson, 400);

        // 业务校验错误与未认证错误形状一致
        Response invalidStatus = get("/api/books?status=done", token);
        assertFieldError(invalidStatus, "status");
        Response missingTitle = post("/api/books", token, Map.of("category", "文学"));
        assertFieldError(missingTitle, "title");
        assertThat(json(get("/api/books", token))).as("错误请求不得写入").isEmpty();
    }

    @Test
    void securityHeadersAreAppliedToSuccessAndErrorResponsesAndNoSessionIsCreated() {
        Response health = get("/api/health", null);
        assertSecurityHeaders(health);
        assertThat(health.headers().firstValue("Set-Cookie")).isEmpty();

        Response unauthorized = get("/api/books", null);
        assertError(unauthorized, 401);
        assertSecurityHeaders(unauthorized);

        Response notFound = get("/api/does-not-exist", registerFresh().token());
        assertError(notFound, 404);
        assertSecurityHeaders(notFound);

        Response registered = post("/api/auth/register", null,
                Map.of("username", uniqueUsername(), "password", DEFAULT_PASSWORD, "displayName", "安全头测试"));
        assertThat(registered.status()).as(registered.body()).isEqualTo(201);
        assertSecurityHeaders(registered);
        assertThat(registered.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(registered.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));

        String token = json(registered).path("token").asText();
        Response me = get("/api/auth/me", token);
        assertThat(me.status()).isEqualTo(200);
        assertSecurityHeaders(me);
        assertThat(me.headers().firstValue("Set-Cookie")).isEmpty();
    }

    private static void assertSecurityHeaders(Response response) {
        assertThat(response.headers().firstValue("X-Content-Type-Options")).as("X-Content-Type-Options").hasValue("nosniff");
        assertThat(response.headers().firstValue("X-Frame-Options")).as("X-Frame-Options").hasValue("DENY");
        assertThat(response.headers().firstValue("Cache-Control")).as("Cache-Control")
                .hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        assertThat(response.headers().firstValue("Pragma")).as("Pragma").hasValueSatisfying(v -> assertThat(v).contains("no-cache"));
        assertThat(response.headers().firstValue("Referrer-Policy")).as("Referrer-Policy").hasValue("no-referrer");
        assertThat(response.headers().firstValue("Content-Security-Policy")).as("Content-Security-Policy")
                .hasValueSatisfying(v -> {
                    assertThat(v).contains("default-src 'none'");
                    assertThat(v).contains("frame-ancestors 'none'");
                });
        assertThat(response.headers().firstValue("Set-Cookie")).as("Bearer API 不应下发 Cookie").isEmpty();
        assertThat(response.headers().firstValue("Server")).as("不暴露服务器版本").satisfiesAnyOf(
                server -> assertThat(server).isEmpty(),
                server -> assertThat(server.get()).doesNotContainIgnoringCase("tomcat"));
    }

    @Test
    void corsAllowsConfiguredOriginsForPreflightAndActualRequests() {
        for (String origin : ALLOWED_ORIGINS) {
            Response preflight = send("OPTIONS", "/api/books", null, null, Map.of(
                    "Origin", origin,
                    "Access-Control-Request-Method", "POST",
                    "Access-Control-Request-Headers", "authorization, content-type"));
            assertThat(preflight.status()).as("预检 " + origin + "：" + preflight.body()).isIn(200, 204);
            assertCorsAllowed(preflight, origin);
            assertThat(preflight.headers().firstValue("Access-Control-Allow-Methods"))
                    .hasValueSatisfying(v -> assertThat(v).contains("GET").contains("POST").contains("PUT").contains("DELETE"));
            assertThat(preflight.headers().firstValue("Access-Control-Allow-Headers")).as("允许请求头")
                    .hasValueSatisfying(v -> assertThat(v.toLowerCase()).contains("authorization").contains("content-type"));
            assertThat(preflight.headers().firstValue("Set-Cookie")).isEmpty();
        }

        // 预检不带 Authorization 也能成功，且各方法/各头（大小写不敏感）均放行
        Response getPreflight = send("OPTIONS", "/api/books", null, null, Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "GET",
                "Access-Control-Request-Headers", "Authorization"));
        assertThat(getPreflight.status()).isIn(200, 204);
        assertCorsAllowed(getPreflight, "http://localhost:5173");

        Response headerPreflight = send("OPTIONS", "/api/books", null, null, Map.of(
                "Origin", "http://127.0.0.1:5500",
                "Access-Control-Request-Method", "PUT",
                "Access-Control-Request-Headers", "Content-Type"));
        assertThat(headerPreflight.status()).isIn(200, 204);
        assertCorsAllowed(headerPreflight, "http://127.0.0.1:5500");

        // 实际请求：注册(201)、读(200)、写(201)、更新(200)、删除(204) 都带 ACAO
        String origin = "http://localhost:5173";
        String username = uniqueUsername();
        Response registered = send("POST", "/api/auth/register", null,
                "{\"username\":\"" + username + "\",\"password\":\"" + DEFAULT_PASSWORD + "\",\"displayName\":\"跨域读者\"}",
                Map.of("Origin", origin));
        assertThat(registered.status()).as(registered.body()).isEqualTo(201);
        assertCorsAllowed(registered, origin);
        String token = json(registered).path("token").asText();

        Response books = send("GET", "/api/books", token, null, Map.of("Origin", "https://z3126.github.io"));
        assertThat(books.status()).as(books.body()).isEqualTo(200);
        assertCorsAllowed(books, "https://z3126.github.io");

        Response created = send("POST", "/api/books", token,
                "{\"title\":\"跨域创建\",\"author\":\"作者\",\"category\":\"文学\",\"status\":\"want\",\"palette\":\"sky\",\"note\":\"\"}",
                Map.of("Origin", "http://127.0.0.1:5500"));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertCorsAllowed(created, "http://127.0.0.1:5500");
        String bookId = json(created).path("id").asText();

        Response updated = send("PUT", "/api/books/" + bookId, token,
                "{\"status\":\"read\",\"rating\":4}", Map.of("Origin", "http://localhost:3000"));
        assertThat(updated.status()).as(updated.body()).isEqualTo(200);
        assertCorsAllowed(updated, "http://localhost:3000");

        Response deleted = send("DELETE", "/api/books/" + bookId, token, null, Map.of("Origin", "http://localhost"));
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(204);
        assertCorsAllowed(deleted, "http://localhost");

        Response ebooks = send("GET", "/api/ebooks", null, null, Map.of("Origin", origin));
        assertThat(ebooks.status()).isEqualTo(200);
        assertCorsAllowed(ebooks, origin);

        // 401 也要带 ACAO，前端才能读到统一错误 JSON
        Response unauthorized = send("GET", "/api/books", null, null, Map.of("Origin", origin));
        assertError(unauthorized, 401);
        assertCorsAllowed(unauthorized, origin);

        // 无 Origin 的头请求不带 CORS 头
        Response noOrigin = get("/api/ebooks", null);
        assertThat(noOrigin.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void corsRejectsUntrustedOriginsMethodsAndHeaders() {
        for (String origin : REJECTED_ORIGINS) {
            Response preflight = send("OPTIONS", "/api/books", null, null, Map.of(
                    "Origin", origin,
                    "Access-Control-Request-Method", "GET"));
            assertCorsRejected(preflight, origin);
            Response actual = send("GET", "/api/health", null, null, Map.of("Origin", origin));
            assertCorsRejected(actual, origin);
        }

        // 即使 Origin 合法，非白名单方法或未声明的请求头也不放行
        Response methodNotAllowed = send("OPTIONS", "/api/health", null, null, Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "PATCH"));
        assertCorsRejected(methodNotAllowed, "http://localhost:5173");
        Response headerNotAllowed = send("OPTIONS", "/api/books", null, null, Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "POST",
                "Access-Control-Request-Headers", "authorization, x-custom-header"));
        assertCorsRejected(headerNotAllowed, "http://localhost:5173");
        Response traceMethod = send("OPTIONS", "/api/books", null, null, Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "TRACE",
                "Access-Control-Request-Headers", "authorization"));
        assertCorsRejected(traceMethod, "http://localhost:5173");

        // 被拒绝的跨域写操作不得落库
        String username = uniqueUsername();
        Response rejectedRegister = send("POST", "/api/auth/register", null,
                "{\"username\":\"" + username + "\",\"password\":\"" + DEFAULT_PASSWORD + "\",\"displayName\":\"不该创建\"}",
                Map.of("Origin", "https://evil.example"));
        assertCorsRejected(rejectedRegister, "https://evil.example");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, username))
                .as("拒绝的跨域请求不应创建用户").isZero();
    }

    @Test
    void filtersDeclareStrictlyIncreasingOrderSoRequestIdAndSecurityHeadersWrapCors() {
        int requestIdOrder = orderOf(requestIdFilter);
        int securityHeadersOrder = orderOf(securityHeadersFilter);
        int corsOrder = orderOf(apiCorsFilter);
        assertThat(requestIdOrder).as("RequestIdFilter 必须在最外层").isLessThan(securityHeadersOrder);
        assertThat(securityHeadersOrder).as("SecurityHeadersFilter 必须先于 CORS 拒绝执行").isLessThan(corsOrder);
    }

    private static int orderOf(Object bean) {
        Order order = AnnotationUtils.findAnnotation(bean.getClass(), Order.class);
        assertThat(order).as("%s 必须显式声明 @Order", bean.getClass().getSimpleName()).isNotNull();
        return order.value();
    }

    @Test
    void serverUsesGracefulShutdownWithABoundedDrainPhase() {
        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isNotBlank();
    }
}
