package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthApiIntegrationTest extends ApiTestSupport {

    @Test
    void registerCreatesUserWithBcryptPasswordHashedTokenAndEmptyShelf() {
        String username = uniqueUsername();
        long before = System.currentTimeMillis();
        Response response = post("/api/auth/register", null,
                Map.of("username", "  " + username + "  ", "password", DEFAULT_PASSWORD, "displayName", "  新读者  "));
        long after = System.currentTimeMillis();

        assertThat(response.status()).as(response.body()).isEqualTo(201);
        JsonNode body = json(response);
        assertExactFields(body, "token", "expiresAt", "user");
        String token = body.path("token").asText();
        assertThat(token).hasSizeGreaterThanOrEqualTo(32).doesNotContain(" ");
        assertThat(body.path("expiresAt").isNumber()).isTrue();
        assertThat(body.path("expiresAt").asLong())
                .isBetween(before + 7 * 86_400_000L - 5_000L, after + 7 * 86_400_000L + 5_000L);

        JsonNode user = body.path("user");
        assertExactFields(user, "id", "username", "displayName", "role");
        assertThat(user.path("id").asLong()).isPositive();
        assertThat(user.path("username").asText()).isEqualTo(username);
        assertThat(user.path("displayName").asText()).isEqualTo("新读者");
        assertThat(user.path("role").asText()).as("注册用户默认角色必须是 reader，请求体中的 role 被忽略并拒绝").isEqualTo("reader");

        Response me = get("/api/auth/me", token);
        assertThat(me.status()).as(me.body()).isEqualTo(200);
        assertExactFields(json(me), "id", "username", "displayName", "role");
        assertThat(json(me)).isEqualTo(user);

        Response shelf = get("/api/books", token);
        assertThat(shelf.status()).isEqualTo(200);
        assertThat(json(shelf).isArray()).isTrue();
        assertThat(json(shelf)).isEmpty();

        long userId = user.path("id").asLong();
        String passwordHash = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, userId);
        assertThat(passwordHash).startsWith("$2").isNotEqualTo(DEFAULT_PASSWORD);
        String tokenHash = jdbcTemplate.queryForObject("SELECT token_hash FROM auth_tokens WHERE user_id = ?", String.class, userId);
        assertThat(tokenHash).isEqualTo(sha256Hex(token)).isNotEqualTo(token).hasSize(64);
        Integer plainTokenRows = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE token_hash = ?", Integer.class, token);
        assertThat(plainTokenRows).isZero();
    }

    @Test
    void registerRejectsUnknownFieldsAndMalformedJsonWithoutCreatingUser() {
        String username = uniqueUsername();
        Map<String, Object> withRole = new HashMap<>(Map.of("username", username, "password", DEFAULT_PASSWORD, "displayName", "读者"));
        withRole.put("role", "ADMIN");
        assertError(post("/api/auth/register", null, withRole), 400);
        assertError(post("/api/auth/register", null, "{\"username\":\"" + username + "\",\"password\":"), 400);
        assertError(post("/api/auth/register", null,
                "{\"username\":123,\"password\":\"" + DEFAULT_PASSWORD + "\",\"displayName\":\"x\"}"), 400);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, username)).isZero();
    }

    @Test
    void registerValidatesUsernamePasswordAndDisplayName() {
        assertFieldError(post("/api/auth/register", null, Map.of("username", "ab", "password", DEFAULT_PASSWORD, "displayName", "读者")), "username");
        assertFieldError(post("/api/auth/register", null, Map.of("username", "a".repeat(21), "password", DEFAULT_PASSWORD, "displayName", "读者")), "username");
        assertFieldError(post("/api/auth/register", null, Map.of("username", "bad name!", "password", DEFAULT_PASSWORD, "displayName", "读者")), "username");
        assertFieldError(post("/api/auth/register", null, Map.of("username", "中文用户", "password", DEFAULT_PASSWORD, "displayName", "读者")), "username");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", "short7!", "displayName", "读者")), "password");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", "x".repeat(73), "displayName", "读者")), "password");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", "密".repeat(25), "displayName", "读者")), "password");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", DEFAULT_PASSWORD, "displayName", "   ")), "displayName");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", DEFAULT_PASSWORD, "displayName", "名".repeat(31))), "displayName");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "password", DEFAULT_PASSWORD)), "displayName");
        assertFieldError(post("/api/auth/register", null, Map.of("password", DEFAULT_PASSWORD, "displayName", "读者")), "username");
        assertFieldError(post("/api/auth/register", null, Map.of("username", uniqueUsername(), "displayName", "读者")), "password");

        // 下界与上界都合法：8 位密码、20 位用户名、30 字显示名
        String username20 = (uniqueUsername() + "0000000000000000000000").substring(0, 20);
        Registration boundary = register(username20, "12345678", "读".repeat(30));
        assertThat(boundary.username()).isEqualTo(username20);
        assertThat(boundary.displayName()).hasSize(30);
        // 72 字节 ASCII 密码是上界
        String username = uniqueUsername();
        Registration maxPassword = register(username, "x".repeat(72), "上界读者");
        Response login = post("/api/auth/login", null, Map.of("username", username, "password", "x".repeat(72)));
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        assertThat(json(login).path("user").path("id").asLong()).isEqualTo(maxPassword.userId());
    }

    @Test
    void duplicateUsernameIsRejectedCaseInsensitively() {
        String username = uniqueUsername();
        register(username, DEFAULT_PASSWORD, "先注册");
        JsonNode error = assertError(post("/api/auth/register", null,
                Map.of("username", username.toUpperCase(), "password", DEFAULT_PASSWORD, "displayName", "抢注")), 409);
        assertThat(error.path("error").asText()).contains("用户名");
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(username) = LOWER(?)", Integer.class, username);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void loginIsCaseInsensitiveForUsernameAndReturnsGeneric401ForBadCredentials() {
        String username = uniqueUsername();
        String password = "An0ther!Pass9";
        Registration registration = register(username, password, "登录读者");

        JsonNode badPassword = assertError(post("/api/auth/login", null,
                Map.of("username", username, "password", "Wr0ng!Passw0rd")), 401);
        JsonNode unknownUser = assertError(post("/api/auth/login", null,
                Map.of("username", "no" + username, "password", password)), 401);
        assertThat(badPassword.path("error").asText()).isEqualTo(unknownUser.path("error").asText());
        assertThat(badPassword.has("fields")).isFalse();
        assertThat(badPassword.path("error").asText()).doesNotContain(username).doesNotContain("密码错误");

        Response ok = post("/api/auth/login", null,
                Map.of("username", "  " + username.toUpperCase() + " ", "password", password));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        JsonNode body = json(ok);
        assertExactFields(body, "token", "expiresAt", "user");
        assertThat(body.path("token").asText()).isNotEqualTo(registration.token());
        assertThat(body.path("expiresAt").isNumber()).isTrue();
        assertThat(body.path("user").path("id").asLong()).isEqualTo(registration.userId());
        assertThat(body.path("user").path("username").asText()).isEqualTo(username);
        assertThat(body.path("user").path("displayName").asText()).isEqualTo("登录读者");

        assertThat(get("/api/auth/me", registration.token()).status()).isEqualTo(200);
        assertThat(get("/api/auth/me", body.path("token").asText()).status()).isEqualTo(200);

        assertFieldError(post("/api/auth/login", null, Map.of("username", username)), "password");
        assertError(post("/api/auth/login", null, Map.of("username", username, "password", "x".repeat(73))), 401);
    }

    @Test
    void logoutRevokesOnlyTheCurrentToken() {
        Registration registration = registerFresh();
        Response login = post("/api/auth/login", null,
                Map.of("username", registration.username(), "password", DEFAULT_PASSWORD));
        assertThat(login.status()).isEqualTo(200);
        String secondToken = json(login).path("token").asText();

        Response logout = post("/api/auth/logout", registration.token(), null);
        assertThat(logout.status()).isEqualTo(204);
        assertThat(logout.body()).isEmpty();

        assertError(get("/api/auth/me", registration.token()), 401);
        assertError(get("/api/books", registration.token()), 401);
        assertThat(get("/api/auth/me", secondToken).status()).isEqualTo(200);
        assertError(post("/api/auth/logout", registration.token(), null), 401);

        assertThat(post("/api/auth/logout", secondToken, null).status()).isEqualTo(204);
        assertError(get("/api/auth/me", secondToken), 401);
    }

    @Test
    void expiredTokensAreRejectedWhilePublicEbooksStayAnonymous() {
        Registration registration = registerFresh();
        int updated = jdbcTemplate.update("UPDATE auth_tokens SET expires_at = ? WHERE token_hash = ?",
                System.currentTimeMillis() - 60_000L, sha256Hex(registration.token()));
        assertThat(updated).isEqualTo(1);

        assertError(get("/api/auth/me", registration.token()), 401);
        assertError(get("/api/books", registration.token()), 401);
        Response ebooks = get("/api/ebooks", registration.token());
        assertThat(ebooks.status()).as("无效或过期令牌访问公开书目仍应 200").isEqualTo(200);
        assertThat(json(ebooks)).hasSize(3);

        Response login = post("/api/auth/login", null,
                Map.of("username", registration.username(), "password", DEFAULT_PASSWORD));
        assertThat(login.status()).isEqualTo(200);
        assertThat(get("/api/auth/me", json(login).path("token").asText()).status()).isEqualTo(200);
    }
}
