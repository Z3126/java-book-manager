package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.api.RateLimitException;
import com.github.z3126.library.dto.AuthDtos.AuthResponse;
import com.github.z3126.library.dto.AuthDtos.LoginRequest;
import com.github.z3126.library.dto.AuthDtos.LogoutAllResponse;
import com.github.z3126.library.dto.AuthDtos.RegisterRequest;
import com.github.z3126.library.dto.AuthDtos.UserView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.security.TokenService;
import com.github.z3126.library.security.TokenService.IssuedToken;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 注册、登录、登出与当前用户查询。
 * 注册/登录成功都会签发新的随机不透明 Bearer 令牌（7 天有效），数据库仅保存其 SHA-256 哈希。
 */
@Service
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final String LOGIN_FAILED_MESSAGE = "用户名或密码不正确";
    private static final String LOGIN_LIMITED_MESSAGE = "登录失败次数过多，请稍后再试";
    private static final String IP_LIMITED_MESSAGE = "请求过于频繁，请稍后再试";
    private static final String REGISTER_CONFLICT_MESSAGE = "用户名已被占用，或注册暂时未能完成，请稍后重试或直接登录";
    /** 固定的合法 BCrypt 哈希：不存在的用户名也执行一次同等成本的比对，避免时间差枚举账号。 */
    private static final String DUMMY_PASSWORD_HASH =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";
    private static final String DEFAULT_ROLE = "reader";

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final LoginRateLimiter loginRateLimiter;
    private final RequestRateLimiter requestRateLimiter;

    public AuthService(JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder, TokenService tokenService,
                       LoginRateLimiter loginRateLimiter, RequestRateLimiter requestRateLimiter) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.loginRateLimiter = loginRateLimiter;
        this.requestRateLimiter = requestRateLimiter;
    }

    public AuthResponse register(RegisterRequest request, String clientIp) {
        Map<String, String> errors = new LinkedHashMap<>();

        String username = request.username() == null ? null : request.username().trim();
        if (username == null || username.isEmpty()) {
            errors.put("username", "用户名不能为空");
        } else if (username.length() < 3 || username.length() > 20) {
            errors.put("username", "用户名长度需为 3–20 个字符");
        } else if (!USERNAME_PATTERN.matcher(username).matches()) {
            errors.put("username", "用户名只能包含字母、数字和下划线");
        }

        // 密码不做 trim，按原样参与哈希；既限制字符数，也限制 BCrypt 的 72 字节上限。
        String password = request.password();
        if (password == null || password.isEmpty()) {
            errors.put("password", "密码不能为空");
        } else if (password.length() < 8 || password.length() > 72) {
            errors.put("password", "密码长度需为 8–72 个字符");
        } else if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            errors.put("password", "密码的 UTF-8 编码不能超过 72 字节");
        }

        String displayName = request.displayName() == null ? null : request.displayName().trim();
        if (displayName == null || displayName.isEmpty()) {
            errors.put("displayName", "显示名称不能为空");
        } else if (displayName.length() > 30) {
            errors.put("displayName", "显示名称不能超过 30 个字符");
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        long limitedSeconds = requestRateLimiter.consumeRegistration(clientIp);
        if (limitedSeconds > 0) {
            throw new RateLimitException(IP_LIMITED_MESSAGE, limitedSeconds);
        }

        // 先做一次 BCrypt 哈希，再查重：让重复用户名与非重复用户名都支付同等的密码处理成本。
        String passwordHash = passwordEncoder.encode(password);
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username_lower = ?", Integer.class, username.toLowerCase(Locale.ROOT));
        if (existing != null && existing > 0) {
            throw ApiException.conflict(REGISTER_CONFLICT_MESSAGE);
        }

        long now = System.currentTimeMillis();
        long userId;
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO users (username, username_lower, password_hash, display_name, created_at, role) "
                                + "VALUES (?, ?, ?, ?, ?, ?)",
                        new String[]{"id"});
                ps.setString(1, username);
                ps.setString(2, username.toLowerCase(Locale.ROOT));
                ps.setString(3, passwordHash);
                ps.setString(4, displayName);
                ps.setLong(5, now);
                ps.setString(6, DEFAULT_ROLE);
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            if (key == null) {
                throw new IllegalStateException("创建用户后未能取得主键");
            }
            userId = key.longValue();
        } catch (DuplicateKeyException e) {
            // 并发注册同名用户时由数据库唯一约束兜底。
            throw ApiException.conflict(REGISTER_CONFLICT_MESSAGE);
        }

        IssuedToken issued = tokenService.issue(userId);
        return new AuthResponse(issued.token(), issued.expiresAt(),
                new UserView(userId, username, displayName, DEFAULT_ROLE));
    }

    public AuthResponse login(LoginRequest request, String clientIp) {
        Map<String, String> errors = new LinkedHashMap<>();
        String rawUsername = request.username();
        String password = request.password();
        if (rawUsername == null || rawUsername.isBlank()) {
            errors.put("username", "用户名不能为空");
        }
        if (password == null || password.isEmpty()) {
            errors.put("password", "密码不能为空");
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }

        String username = rawUsername.trim();
        long ipLimitedSeconds = requestRateLimiter.consumeIpLogin(clientIp);
        if (ipLimitedSeconds > 0) {
            throw new RateLimitException(IP_LIMITED_MESSAGE, ipLimitedSeconds);
        }
        // 锁定期内直接 429：即使密码正确也不校验、不签发、不延长窗口。
        long retryAfterSeconds = loginRateLimiter.retryAfterSeconds(username, clientIp);
        if (retryAfterSeconds > 0) {
            throw new RateLimitException(LOGIN_LIMITED_MESSAGE, retryAfterSeconds);
        }

        List<UserRow> rows = jdbcTemplate.query(
                "SELECT id, username, display_name, password_hash, role FROM users WHERE username_lower = ?",
                (rs, rowNum) -> new UserRow(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name"), rs.getString("password_hash"), rs.getString("role")),
                username.toLowerCase(Locale.ROOT));
        UserRow row = rows.isEmpty() ? null : rows.get(0);
        // 未知用户名与错误密码返回完全一致的消息，避免枚举账号。
        boolean matches = passwordMatches(password, row == null ? DUMMY_PASSWORD_HASH : row.passwordHash());
        if (row == null || !matches) {
            // 失败按（用户名, 客户端 IP）计数；第 5 次失败后锁定到窗口结束，第 6 次起返回 429。
            loginRateLimiter.recordFailure(username, clientIp);
            throw ApiException.unauthorized(LOGIN_FAILED_MESSAGE);
        }

        // 登录成功清除该键的失败记录。
        loginRateLimiter.clear(username, clientIp);
        IssuedToken issued = tokenService.issue(row.id());
        return new AuthResponse(issued.token(), issued.expiresAt(),
                new UserView(row.id(), row.username(), row.displayName(), row.role()));
    }

    public UserView me(AuthUser user) {
        return new UserView(user.id(), user.username(), user.displayName(), user.role());
    }

    /** 撤销当前请求所用令牌（幂等；重复调用或已被撤销时由安全链提前返回 401）。 */
    public void logout(String currentTokenHash) {
        tokenService.revokeByHash(currentTokenHash);
    }

    /** 撤销当前用户的全部令牌（包括本次请求所用令牌），返回撤销数量；旧令牌随即 401。 */
    public LogoutAllResponse logoutAll(AuthUser user) {
        return new LogoutAllResponse(tokenService.revokeAllByUserId(user.id()));
    }

    private boolean passwordMatches(String rawPassword, String encodedPassword) {
        try {
            return passwordEncoder.matches(rawPassword, encodedPassword);
        } catch (IllegalArgumentException e) {
            // 超过 BCrypt 长度限制或哈希格式异常一律按密码不匹配处理。
            return false;
        }
    }

    private record UserRow(long id, String username, String displayName, String passwordHash, String role) {
    }
}
