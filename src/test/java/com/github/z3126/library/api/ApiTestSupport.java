package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 黑盒 HTTP 集成测试底座：只通过公开的 REST 契约访问后端，不依赖任何实现类。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
abstract class ApiTestSupport {

    protected static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private static final AtomicLong USER_SEQ = new AtomicLong(100_000L + (System.nanoTime() & 0xFFFFFFL));
    private static final AtomicLong ISBN_SEQ = new AtomicLong(1_000_000L + (System.nanoTime() & 0xFFFFFFFL));

    protected static final String DEFAULT_PASSWORD = "Passw0rd!123";

    @LocalServerPort
    protected int port;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    protected record Response(int status, java.net.http.HttpHeaders headers, String body) {
        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    protected record Registration(String token, long userId, String username, String displayName) {
    }

    protected URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    protected Response call(String method, String path, String token, Object body, Map<String, String> extraHeaders) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(30));
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                String json = body instanceof String text ? text : objectMapper.writeValueAsString(body);
                builder.header("Content-Type", "application/json");
                builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            }
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            if (extraHeaders != null) {
                extraHeaders.forEach(builder::header);
            }
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected Response get(String path, String token) {
        return call("GET", path, token, null, null);
    }

    protected Response post(String path, String token, Object body) {
        return call("POST", path, token, body, null);
    }

    protected Response put(String path, String token, Object body) {
        return call("PUT", path, token, body, null);
    }

    protected Response delete(String path, String token) {
        return call("DELETE", path, token, null, null);
    }

    protected Response options(String path, String origin, String requestMethod, String requestHeaders) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Origin", origin);
        headers.put("Access-Control-Request-Method", requestMethod);
        if (requestHeaders != null) {
            headers.put("Access-Control-Request-Headers", requestHeaders);
        }
        return call("OPTIONS", path, null, null, headers);
    }

    protected JsonNode json(Response response) {
        try {
            return objectMapper.readTree(response.body());
        } catch (Exception e) {
            throw new AssertionError("响应不是合法 JSON：status=" + response.status() + " body=" + response.body(), e);
        }
    }

    /** 断言错误响应：给定状态码、JSON 类型、非空中文 error 消息，并返回错误体。 */
    protected JsonNode assertError(Response response, int expectedStatus) {
        assertThat(response.status()).as("HTTP 状态，body=%s", response.body()).isEqualTo(expectedStatus);
        assertThat(response.header("Content-Type")).as("错误响应必须为 JSON").contains("application/json");
        JsonNode body = json(response);
        assertThat(body.isObject()).as("错误体应为 JSON 对象：%s", response.body()).isTrue();
        String error = body.path("error").asText();
        assertThat(error).as("错误体需包含 error 消息：%s", response.body()).isNotBlank();
        assertThat(error).as("错误消息应为中文：%s", error).containsPattern("[\\u4e00-\\u9fa5]");
        return body;
    }

    protected JsonNode assertFieldError(Response response, String field) {
        JsonNode body = assertError(response, 400);
        assertThat(body.path("fields").isObject()).as("校验错误需带 fields 对象：%s", response.body()).isTrue();
        assertThat(body.path("fields").path(field).asText()).as("字段 %s 的错误消息 (%s)", field, response.body()).isNotBlank();
        return body;
    }

    protected static void assertExactFields(JsonNode node, String... expected) {
        List<String> actual = new ArrayList<>();
        node.fieldNames().forEachRemaining(actual::add);
        assertThat(actual).containsExactlyInAnyOrder(expected);
    }

    protected static String uniqueUsername() {
        return "u_" + Long.toString(USER_SEQ.incrementAndGet(), 36);
    }

    protected static String uniqueIsbn13() {
        return "978" + String.format("%010d", ISBN_SEQ.incrementAndGet() % 10_000_000_000L);
    }

    protected Registration register(String username, String password, String displayName) {
        Response response = post("/api/auth/register", null,
                Map.of("username", username, "password", password, "displayName", displayName));
        assertThat(response.status()).as("注册失败：%s", response.body()).isEqualTo(201);
        JsonNode body = json(response);
        JsonNode user = body.path("user");
        return new Registration(body.path("token").asText(), user.path("id").asLong(),
                user.path("username").asText(), user.path("displayName").asText());
    }

    /** 每次调用都注册一个新用户，测试之间不共享账号与数据。 */
    protected Registration registerFresh() {
        return register(uniqueUsername(), DEFAULT_PASSWORD, "测试读者");
    }

    /** 仅测试用：把已注册用户提升为 admin，以覆盖需要馆藏写权限的旧用例（注册接口本身不能指定角色）。 */
    protected void promoteToAdmin(long userId) {
        int updated = jdbcTemplate.update("UPDATE users SET role = 'admin' WHERE id = ?", userId);
        assertThat(updated).as("测试用户提升为 admin 失败，userId=%s", userId).isEqualTo(1);
    }

    protected Registration registerAdmin() {
        Registration user = registerFresh();
        promoteToAdmin(user.userId());
        return user;
    }

    protected Map<String, Object> book(String title, String author, String category, String status,
                                       Integer rating, String palette, String note) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("author", author);
        body.put("category", category);
        body.put("status", status);
        body.put("rating", rating);
        body.put("palette", palette);
        body.put("note", note);
        return body;
    }

    protected String createBook(String token, Map<String, Object> payload) {
        Response response = post("/api/books", token, payload);
        assertThat(response.status()).as("创建个人图书失败：%s", response.body()).isEqualTo(201);
        return json(response).path("id").asText();
    }

    protected Map<String, Object> catalogBook(String title, String author, String category, String isbn,
                                              Object price, Integer stock) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("author", author);
        body.put("category", category);
        body.put("isbn", isbn);
        body.put("price", price);
        body.put("stock", stock);
        return body;
    }

    protected static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected static String q(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 单键 JSON 对象，允许值为 null（Map.of 不接受 null）。 */
    protected static Map<String, Object> mapWith(String key, Object value) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(key, value);
        return body;
    }

    /** 在数组中按数值 id 查找元素；找不到返回 null。 */
    protected static JsonNode findById(JsonNode array, long id) {
        for (JsonNode node : array) {
            if (node.path("id").asLong() == id) {
                return node;
            }
        }
        return null;
    }
}
