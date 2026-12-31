package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.z3126.library.security.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 账号安全相关的 HTTP 集成测试：登录失败限流（429 + Retry-After）、令牌数量上限与过期清理、logout-all。
 */
class AuthSecurityIntegrationTest extends ApiTestSupport {

    private static final String WRONG_PASSWORD = "Wr0ng-Password!";

    @Autowired
    private TokenService tokenService;

    private Response login(String username, String password) {
        return post("/api/auth/login", null, Map.of("username", username, "password", password));
    }

    @Test
    void sixthFailedLoginIsRateLimitedWithRetryAfterAndCorrectPasswordIsRejectedDuringLock() {
        Registration user = registerFresh();
        String username = user.username();

        // 前 5 次错误密码：401，普通错误体（不带 retryAfter）
        for (int i = 1; i <= 5; i++) {
            Response failed = login(username, WRONG_PASSWORD);
            JsonNode body = assertError(failed, 401);
            assertThat(body.path("retryAfter").isMissingNode()).as("第 %d 次失败尚未触发限流", i).isTrue();
            assertThat(failed.header("Retry-After")).isNull();
        }

        // 第 6 次（错误密码）：429 + Retry-After 头 + JSON retryAfter/retryAfterSeconds（秒）
        Response sixth = login(username, WRONG_PASSWORD);
        assertThat(sixth.status()).as(sixth.body()).isEqualTo(429);
        assertThat(sixth.header("Content-Type")).contains("application/json");
        JsonNode body = json(sixth);
        assertExactFields(body, "error", "retryAfter", "retryAfterSeconds", "retryAfterUnit");
        assertThat(body.path("error").asText()).isNotBlank();
        assertThat(body.path("retryAfterUnit").asText()).isEqualTo("seconds");
        long retryAfter = body.path("retryAfter").asLong();
        long retryAfterSeconds = body.path("retryAfterSeconds").asLong();
        assertThat(retryAfter).isEqualTo(retryAfterSeconds).isBetween(1L, 900L);
        assertThat(sixth.header("Retry-After")).as("Retry-After 头（单位：秒）应与 JSON 一致").isEqualTo(Long.toString(retryAfterSeconds));

        // 锁定期内即使密码正确也返回 429，且不会刷新令牌
        int tokensBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId());
        Response correctDuringLock = login(username, DEFAULT_PASSWORD);
        assertThat(correctDuringLock.status()).as(correctDuringLock.body()).isEqualTo(429);
        assertThat(json(correctDuringLock).path("retryAfterSeconds").asLong()).isBetween(1L, 900L);
        assertThat(correctDuringLock.header("Retry-After")).isNotBlank();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId()))
                .as("429 不得签发令牌").isEqualTo(tokensBefore);

        // 其它用户名、以及大小写变体之外的账号不受影响（用演示账户之外的临时账号）
        Registration other = registerFresh();
        assertThat(login(other.username(), DEFAULT_PASSWORD).status()).isEqualTo(200);

        // 模拟 15 分钟窗口结束：把该键的窗口起点前移 901 秒，锁定期随之失效
        int shifted = jdbcTemplate.update(
                "UPDATE login_attempts SET window_started_at = window_started_at - ? WHERE username_lower = ? AND client_ip = ?",
                901_000L, username.toLowerCase(), "127.0.0.1");
        // 客户端 IP 可能是 IPv6 回环（::1），按用户名兜底更新
        if (shifted == 0) {
            jdbcTemplate.update("UPDATE login_attempts SET window_started_at = window_started_at - ? WHERE username_lower = ?",
                    901_000L, username.toLowerCase());
        }
        assertThat(login(username, DEFAULT_PASSWORD).status()).as("窗口结束后正确密码应可登录").isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM login_attempts WHERE username_lower = ?", Integer.class, username.toLowerCase()))
                .as("成功登录清除该键").isZero();
        // 清除后再次失败不会立即被锁
        assertError(login(username, WRONG_PASSWORD), 401);
        assertThat(login(username, DEFAULT_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void windowExpiryAllowsRetryEvenWithoutSuccessfulLoginAndNewWindowStartsFresh() {
        Registration user = registerFresh();
        String username = user.username();
        for (int i = 0; i < 5; i++) {
            assertError(login(username, WRONG_PASSWORD), 401);
        }
        assertError(login(username, DEFAULT_PASSWORD), 429);

        // 窗口过期后尚未有人访问：直接尝试错误密码一次应得到 401（新窗口第 1 次），而不是 429
        jdbcTemplate.update("UPDATE login_attempts SET window_started_at = window_started_at - ? WHERE username_lower = ?",
                901_000L, username.toLowerCase());
        assertError(login(username, WRONG_PASSWORD), 401);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT failed_count FROM login_attempts WHERE username_lower = ?", Integer.class, username.toLowerCase()))
                .as("窗口过期后失败计数从 1 重新开始").isEqualTo(1);

        // 同一窗口内还能再失败 3 次（累计 4 次仍不锁），第 5 次才锁
        for (int i = 0; i < 3; i++) {
            assertError(login(username, WRONG_PASSWORD), 401);
        }
        assertThat(login(username, DEFAULT_PASSWORD).status()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM login_attempts WHERE username_lower = ?", Integer.class, username.toLowerCase()))
                .isZero();
    }

    @Test
    void fiftyLoginsKeepActiveTokensBoundedAndNewestTokensWork() {
        Registration user = registerFresh();
        List<String> issued = new ArrayList<>();
        issued.add(user.token());
        for (int i = 1; i <= 50; i++) {
            Response response = login(user.username(), DEFAULT_PASSWORD);
            assertThat(response.status()).as("第 %d 次登录：%s", i, response.body()).isEqualTo(200);
            JsonNode body = json(response);
            assertExactFields(body, "token", "expiresAt", "user");
            issued.add(body.path("token").asText());
        }

        int activeRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId());
        assertThat(activeRows).as("连续 51 次签发后 auth_tokens 行数应被上限约束").isEqualTo(10);

        // 连续 50 次登录后行的 created_at 互不相同，最新的 10 个令牌（第 42 次签发起）有效，其余 401
        Integer distinctCreatedAt = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT created_at) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId());
        assertThat(distinctCreatedAt).isEqualTo(activeRows);
        for (int i = 0; i < issued.size(); i++) {
            int status = get("/api/auth/me", issued.get(i)).status();
            if (i < issued.size() - 10) {
                assertThat(status).as("被逐出的旧令牌 #%d 应 401", i).isEqualTo(401);
            } else {
                assertThat(status).as("最新 10 个令牌 #%d 应有效", i).isEqualTo(200);
            }
        }
        assertThat(get("/api/auth/me", issued.get(issued.size() - 1)).status()).isEqualTo(200);
    }

    @Test
    void expiredTokensAreCleanedByDailyTaskAndBeforeEachIssue() {
        Registration user = registerFresh();
        long userId = user.userId();

        // 直接写入两条早已过期的令牌（模拟历史遗留）
        jdbcTemplate.update("INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                sha256Hex("expired-token-1"), userId, 1_000L, 900L);
        jdbcTemplate.update("INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                sha256Hex("expired-token-2"), userId, 2_000L, 1_900L);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, userId)).isEqualTo(3);

        int removed = tokenService.cleanupExpiredTokens();
        assertThat(removed).as("每日清理任务删除全部过期令牌").isGreaterThanOrEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, userId))
                .as("只保留未过期令牌").isEqualTo(1);
        assertThat(get("/api/auth/me", user.token()).status()).as("清理过期令牌不影响有效令牌").isEqualTo(200);

        // 再插入一条已过期令牌，不调用定时任务，只做一次普通登录：签发前清理应把它删掉
        jdbcTemplate.update("INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                sha256Hex("expired-token-3"), userId, 3_000L, 2_900L);
        Response login = login(user.username(), DEFAULT_PASSWORD);
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        String newToken = json(login).path("token").asText();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE token_hash = ?", Integer.class, sha256Hex("expired-token-3")))
                .as("登录签发前清理过期令牌").isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, userId)).isEqualTo(2);
        assertThat(get("/api/auth/me", newToken).status()).isEqualTo(200);
        assertThat(get("/api/auth/me", user.token()).status()).isEqualTo(200);
    }

    @Test
    void logoutAllRevokesEveryTokenOfCurrentUserImmediatelyAndReturnsCount() {
        Registration user = registerFresh();
        List<String> tokens = new ArrayList<>();
        tokens.add(user.token());
        for (int i = 0; i < 3; i++) {
            Response login = login(user.username(), DEFAULT_PASSWORD);
            assertThat(login.status()).as(login.body()).isEqualTo(200);
            tokens.add(json(login).path("token").asText());
        }
        Registration bystander = registerFresh();

        // 未认证调用 → 401
        assertError(post("/api/auth/logout-all", null, null), 401);

        Response response = post("/api/auth/logout-all", tokens.get(1), null);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        JsonNode body = json(response);
        assertExactFields(body, "revoked");
        assertThat(body.path("revoked").asLong()).as("撤销当前用户全部 4 个令牌").isEqualTo(4L);

        // 旧令牌立即全部 401
        for (String token : tokens) {
            assertThat(get("/api/auth/me", token).status()).as("logout-all 后旧令牌应失效").isEqualTo(401);
            assertError(get("/api/books", token), 401);
        }
        assertError(post("/api/auth/logout-all", tokens.get(1), null), 401);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id = ?", Integer.class, user.userId())).isZero();

        // 其他用户不受影响
        assertThat(get("/api/auth/me", bystander.token()).status()).isEqualTo(200);

        // 撤销后重新登录可正常获得新令牌
        Response relogin = login(user.username(), DEFAULT_PASSWORD);
        assertThat(relogin.status()).isEqualTo(200);
        assertThat(get("/api/auth/me", json(relogin).path("token").asText()).status()).isEqualTo(200);
    }
}
