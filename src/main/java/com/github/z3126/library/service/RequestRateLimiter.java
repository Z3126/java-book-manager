package com.github.z3126.library.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * 与账号无关的请求限流（数据库持久化，多实例共享）：
 * 按（scope, 客户端 IP）做固定窗口计数，用于注册与登录的全局单 IP 配额。
 * 行锁（SELECT ... FOR UPDATE）让同一 key 的并发请求串行计数；首次插入并发冲突时重试读取已有行。
 */
@Service
public class RequestRateLimiter {

    private static final int MAX_RETRIES = 3;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final int registrationMaxAttempts;
    private final long registrationWindowSeconds;
    private final int ipLoginMaxAttempts;
    private final long ipLoginWindowSeconds;

    public RequestRateLimiter(JdbcTemplate jdbcTemplate, Clock clock,
                              @Value("${app.registration-limit.max-attempts:10}") int registrationMaxAttempts,
                              @Value("${app.registration-limit.window-seconds:3600}") long registrationWindowSeconds,
                              @Value("${app.ip-login-limit.max-attempts:60}") int ipLoginMaxAttempts,
                              @Value("${app.ip-login-limit.window-seconds:900}") long ipLoginWindowSeconds) {
        if (registrationMaxAttempts <= 0 || registrationWindowSeconds <= 0
                || ipLoginMaxAttempts <= 0 || ipLoginWindowSeconds <= 0) {
            throw new IllegalArgumentException("注册/登录 IP 限流阈值与窗口必须为正数");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.registrationMaxAttempts = registrationMaxAttempts;
        this.registrationWindowSeconds = registrationWindowSeconds;
        this.ipLoginMaxAttempts = ipLoginMaxAttempts;
        this.ipLoginWindowSeconds = ipLoginWindowSeconds;
    }

    /** 消耗一次注册配额；返回 0 表示放行，否则返回需要等待的秒数。 */
    public long consumeRegistration(String clientIp) {
        return consume("register", clientIp, registrationMaxAttempts, registrationWindowSeconds);
    }

    /** 消耗一次登录 IP 配额；返回 0 表示放行，否则返回需要等待的秒数。 */
    public long consumeIpLogin(String clientIp) {
        return consume("login_ip", clientIp, ipLoginMaxAttempts, ipLoginWindowSeconds);
    }

    @Transactional
    public long consume(String scope, String subject, int maxAttempts, long windowSeconds) {
        long now = clock.millis();
        long windowMillis = windowSeconds * 1000L;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            List<WindowRow> rows = jdbcTemplate.query(
                    "SELECT attempt_count, window_started_at FROM auth_rate_limits "
                            + "WHERE scope = ? AND subject_key = ? FOR UPDATE",
                    (rs, rowNum) -> new WindowRow(rs.getInt("attempt_count"), rs.getLong("window_started_at")),
                    scope, subject);
            if (rows.isEmpty()) {
                try {
                    jdbcTemplate.update(
                            "INSERT INTO auth_rate_limits (scope, subject_key, attempt_count, window_started_at, expires_at) "
                                    + "VALUES (?, ?, ?, ?, ?)",
                            scope, subject, 1, now, now + windowMillis);
                    return 0L;
                } catch (DuplicateKeyException concurrentInsert) {
                    // 另一个实例刚插入同一 key：重新读取并走更新分支，避免漏计一次请求。
                    continue;
                }
            }
            WindowRow row = rows.get(0);
            if (now - row.windowStartedAt() >= windowMillis) {
                jdbcTemplate.update(
                        "UPDATE auth_rate_limits SET attempt_count = 1, window_started_at = ?, expires_at = ? "
                                + "WHERE scope = ? AND subject_key = ?",
                        now, now + windowMillis, scope, subject);
                return 0L;
            }
            if (row.attemptCount() >= maxAttempts) {
                long remainingMillis = row.windowStartedAt() + windowMillis - now;
                return Math.max(1L, (remainingMillis + 999L) / 1000L);
            }
            jdbcTemplate.update(
                    "UPDATE auth_rate_limits SET attempt_count = attempt_count + 1, expires_at = ? "
                            + "WHERE scope = ? AND subject_key = ?",
                    now + windowMillis, scope, subject);
            return 0L;
        }
        throw new IllegalStateException("无法更新请求限流计数，请稍后重试");
    }

    /** 每日清理已过期计数行，避免注册/登录 IP 记录无限增长。 */
    @Scheduled(cron = "${app.rate-limit.cleanup-cron:0 45 3 * * *}", zone = "Asia/Shanghai")
    public int cleanupExpired() {
        return jdbcTemplate.update("DELETE FROM auth_rate_limits WHERE expires_at <= ?", clock.millis());
    }

    private record WindowRow(int attemptCount, long windowStartedAt) {
    }
}
