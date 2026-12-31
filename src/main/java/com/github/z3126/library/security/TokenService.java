package com.github.z3126.library.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * 无状态随机不透明 Bearer 令牌：仅数据库保存 SHA-256 哈希，明文只在签发时返回一次。
 * 令牌行数有界：签发前清理全部过期令牌，并把同一用户的活跃令牌限制在 maxPerUser 以内（逐出最旧）。
 */
@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);

    /** 令牌有效期：7 天。 */
    public static final long TOKEN_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000;
    private static final int TOKEN_BYTES = 32;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final int maxPerUser;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenService(JdbcTemplate jdbcTemplate, Clock clock,
                        @Value("${app.tokens.max-per-user:10}") int maxPerUser) {
        if (maxPerUser < 1) {
            throw new IllegalArgumentException("app.tokens.max-per-user 必须大于等于 1");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.maxPerUser = maxPerUser;
    }

    public record IssuedToken(String token, long expiresAt) {
    }

    /**
     * 签发新令牌（事务内）：先清理过期令牌，再写入新令牌，超出上限时逐出该用户最旧的令牌。
     * created_at 取 max(当前时间, 该用户已有令牌的最大 created_at + 1)，保证“最新签发”在同毫秒并发下仍可判定。
     */
    @Transactional
    public IssuedToken issue(long userId) {
        long now = clock.millis();
        cleanupExpiredTokens();

        Long latest = jdbcTemplate.queryForObject(
                "SELECT MAX(created_at) FROM auth_tokens WHERE user_id = ?", Long.class, userId);
        long createdAt = latest == null ? now : Math.max(now, latest + 1);
        long expiresAt = createdAt + TOKEN_TTL_MILLIS;

        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String tokenHash = sha256Hex(token);
        jdbcTemplate.update(
                "INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                tokenHash, userId, expiresAt, createdAt);

        List<String> hashes = jdbcTemplate.queryForList(
                "SELECT token_hash FROM auth_tokens WHERE user_id = ? ORDER BY created_at DESC, token_hash DESC",
                String.class, userId);
        if (hashes.size() > maxPerUser) {
            for (String stale : hashes.subList(maxPerUser, hashes.size())) {
                if (!stale.equals(tokenHash)) {
                    jdbcTemplate.update("DELETE FROM auth_tokens WHERE token_hash = ? AND user_id = ?", stale, userId);
                }
            }
        }
        return new IssuedToken(token, expiresAt);
    }

    /**
     * 每日定时清理过期令牌；也可在测试或运维脚本中直接调用。
     *
     * @return 被删除的过期令牌行数
     */
    @Scheduled(cron = "${app.tokens.cleanup-cron:0 30 3 * * *}", zone = "Asia/Shanghai")
    public int cleanupExpiredTokens() {
        long now = clock.millis();
        int removed = jdbcTemplate.update("DELETE FROM auth_tokens WHERE expires_at <= ?", now);
        if (removed > 0) {
            log.info("已清理过期令牌 {} 条", removed);
        }
        return removed;
    }

    /**
     * @return 令牌有效且未过期时对应用户；否则返回 null（调用方按匿名继续）
     */
    public AuthUser authenticate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String hash = sha256Hex(token);
        long now = clock.millis();
        List<AuthUser> found = jdbcTemplate.query(
                "SELECT u.id, u.username, u.display_name, u.role FROM auth_tokens t JOIN users u ON u.id = t.user_id "
                        + "WHERE t.token_hash = ? AND t.expires_at > ?",
                (rs, rowNum) -> new AuthUser(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name"), rs.getString("role")),
                hash, now);
        return found.isEmpty() ? null : found.get(0);
    }

    /** 按数据库中的令牌哈希撤销令牌（登出）。 */
    public void revokeByHash(String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            return;
        }
        jdbcTemplate.update("DELETE FROM auth_tokens WHERE token_hash = ?", tokenHash);
    }

    /** 撤销某用户的全部令牌（logout-all），返回实际删除的行数。 */
    public int revokeAllByUserId(long userId) {
        return jdbcTemplate.update("DELETE FROM auth_tokens WHERE user_id = ?", userId);
    }

    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前运行环境缺少 SHA-256 实现", e);
        }
    }
}
