package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 注册与登录的全局限流：独立上下文，使用较小的阈值验证 429、Retry-After 与伪造转发头无效。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.registration-limit.max-attempts=2",
        "app.registration-limit.window-seconds=3600",
        "app.ip-login-limit.max-attempts=3",
        "app.ip-login-limit.window-seconds=900",
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:reading_workspace_abuse;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class AuthAbuseLimitIntegrationTest extends ApiTestSupport {

    @Test
    void registrationAndLoginAreLimitedPerClientIpAndSpoofedForwardedForIsIgnored() {
        String first = uniqueUsername();
        String second = uniqueUsername();
        String blocked = uniqueUsername();
        assertThat(post("/api/auth/register", null,
                Map.of("username", first, "password", DEFAULT_PASSWORD, "displayName", "注册一")).status()).isEqualTo(201);
        assertThat(post("/api/auth/register", null,
                Map.of("username", second, "password", DEFAULT_PASSWORD, "displayName", "注册二")).status()).isEqualTo(201);

        Response limited = call("POST", "/api/auth/register", null,
                Map.of("username", blocked, "password", DEFAULT_PASSWORD, "displayName", "注册三"),
                Map.of("X-Forwarded-For", "203.0.113.9"));
        JsonNode body = assertError(limited, 429);
        assertThat(body.path("retryAfterSeconds").asLong()).isBetween(1L, 3600L);
        assertThat(limited.header("Retry-After")).isEqualTo(body.path("retryAfterSeconds").asText());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, blocked)).isZero();

        for (int i = 0; i < 3; i++) {
            assertThat(post("/api/auth/login", null,
                    Map.of("username", first, "password", DEFAULT_PASSWORD)).status()).isEqualTo(200);
        }
        Response loginLimited = call("POST", "/api/auth/login", null,
                Map.of("username", second, "password", DEFAULT_PASSWORD),
                Map.of("X-Forwarded-For", "203.0.113.10"));
        JsonNode loginBody = assertError(loginLimited, 429);
        assertThat(loginBody.path("retryAfterSeconds").asLong()).isBetween(1L, 900L);
        assertThat(loginLimited.header("Retry-After")).isEqualTo(loginBody.path("retryAfterSeconds").asText());
    }
}
