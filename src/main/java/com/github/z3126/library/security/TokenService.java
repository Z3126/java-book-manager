package com.github.z3126.library.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * 无状态随机不透明 Bearer 令牌：仅数据库保存 SHA-256 哈希，明文只在签发时返回一次。
 */
@Service
public class TokenService {

    /** 令牌有效期：7 天。 */
    public static final long TOKEN_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000;
    private static final int TOKEN_BYTES = 32;

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record IssuedToken(String token, long expiresAt) {
    }

    public IssuedToken issue(long userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        long expiresAt = now + TOKEN_TTL_MILLIS;
        jdbcTemplate.update(
                "INSERT INTO auth_tokens (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)",
                sha256Hex(token), userId, expiresAt, now);
        return new IssuedToken(token, expiresAt);
    }

    /**
     * @return 令牌有效且未过期时对应用户；否则返回 null（调用方按匿名继续）
     */
    public AuthUser authenticate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String hash = sha256Hex(token);
        long now = System.currentTimeMillis();
        List<AuthUser> found = jdbcTemplate.query(
                "SELECT u.id, u.username, u.display_name FROM auth_tokens t JOIN users u ON u.id = t.user_id "
                        + "WHERE t.token_hash = ? AND t.expires_at > ?",
                (rs, rowNum) -> new AuthUser(rs.getLong("id"), rs.getString("username"), rs.getString("display_name")),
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

    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前运行环境缺少 SHA-256 实现", e);
        }
    }
}
