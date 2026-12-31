package com.github.z3126.library.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Locale;

/**
 * 登录失败限流（数据库持久化，多实例共享）：
 * 以（小写用户名, 客户端 IP）为键，固定窗口 windowSeconds（默认 15 分钟）内最多 maxFailures（默认 5）次失败。
 * 第 5 次失败后该键被锁定到窗口结束，窗口内后续尝试（包括携带正确密码）一律 429；窗口结束后计数清零。
 * 登录成功清除该键。客户端 IP 取 servlet 容器的 remoteAddr，不信任可被伪造的转发头。
 */
@Service
public class LoginRateLimiter {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final long windowMillis;
    private final int maxFailures;

    public LoginRateLimiter(JdbcTemplate jdbcTemplate, Clock clock,
                            @Value("${app.login-limit.window-seconds:900}") long windowSeconds,
                            @Value("${app.login-limit.max-failures:5}") int maxFailures) {
        if (windowSeconds <= 0 || maxFailures <= 0) {
            throw new IllegalArgumentException("登录限流窗口与最大失败次数必须为正数");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.windowMillis = windowSeconds * 1000L;
        this.maxFailures = maxFailures;
    }

    /**
     * @return 当前处于锁定期时返回剩余秒数（向上取整，至少 1）；否则返回 0
     */
    public long retryAfterSeconds(String username, String clientIp) {
        long now = clock.millis();
        List<AttemptRow> rows = read(username, clientIp);
        if (rows.isEmpty()) {
            return 0;
        }
        AttemptRow row = rows.get(0);
        return evaluate(row, now);
    }

    /** 记录一次登录失败；达到上限后把该键锁定到窗口结束。 */
    public void recordFailure(String username, String clientIp) {
        long now = clock.millis();
        List<AttemptRow> rows = read(username, clientIp);
        AttemptRow row = rows.isEmpty() ? null : rows.get(0);
        if (row != null && now - row.windowStartedAt() >= windowMillis) {
            // 旧窗口已结束：从这次失败开始一个新窗口
            delete(username, clientIp);
            row = null;
        }
        int failures = row == null ? 1 : row.failedCount() + 1;
        long windowStartedAt = row == null ? now : row.windowStartedAt();
        Long lockedUntil = failures >= maxFailures ? windowStartedAt + windowMillis : null;
        int updated = jdbcTemplate.update(
                "UPDATE login_attempts SET failed_count = ?, window_started_at = ?, locked_until = ? "
                        + "WHERE username_lower = ? AND client_ip = ?",
                failures, windowStartedAt, lockedUntil, keyUsername(username), clientIp);
        if (updated == 0) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO login_attempts (username_lower, client_ip, failed_count, window_started_at, locked_until) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        keyUsername(username), clientIp, failures, windowStartedAt, lockedUntil);
            } catch (DuplicateKeyException e) {
                // 并发失败同时插入：退回到累加更新。
                jdbcTemplate.update(
                        "UPDATE login_attempts SET failed_count = failed_count + 1, locked_until = ? "
                                + "WHERE username_lower = ? AND client_ip = ?",
                        lockedUntil, keyUsername(username), clientIp);
            }
        }
    }

    /** 登录成功后清除该键的失败记录。 */
    public void clear(String username, String clientIp) {
        delete(username, clientIp);
    }

    /** 每日清理窗口已过期的记录，避免 login_attempts 只增不减。 */
    @Scheduled(cron = "${app.login-limit.cleanup-cron:0 15 3 * * *}", zone = "Asia/Shanghai")
    public int cleanupExpired() {
        return jdbcTemplate.update("DELETE FROM login_attempts WHERE window_started_at <= ?",
                clock.millis() - windowMillis);
    }

    private long evaluate(AttemptRow row, long now) {
        boolean windowExpired = now - row.windowStartedAt() >= windowMillis;
        if (windowExpired) {
            delete(row.usernameLower(), row.clientIp());
            return 0;
        }
        if (row.lockedUntil() != null && row.lockedUntil() > now) {
            long remainingMillis = row.lockedUntil() - now;
            return Math.max(1L, (remainingMillis + 999L) / 1000L);
        }
        return 0;
    }

    private List<AttemptRow> read(String username, String clientIp) {
        return jdbcTemplate.query(
                "SELECT username_lower, client_ip, failed_count, window_started_at, locked_until "
                        + "FROM login_attempts WHERE username_lower = ? AND client_ip = ?",
                (rs, rowNum) -> {
                    long locked = rs.getLong("locked_until");
                    Long lockedUntil = rs.wasNull() ? null : locked;
                    return new AttemptRow(rs.getString("username_lower"), rs.getString("client_ip"),
                            rs.getInt("failed_count"), rs.getLong("window_started_at"), lockedUntil);
                },
                keyUsername(username), clientIp);
    }

    private void delete(String username, String clientIp) {
        jdbcTemplate.update("DELETE FROM login_attempts WHERE username_lower = ? AND client_ip = ?",
                keyUsername(username), clientIp);
    }

    private static String keyUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private record AttemptRow(String usernameLower, String clientIp, int failedCount,
                              long windowStartedAt, Long lockedUntil) {
    }
}
