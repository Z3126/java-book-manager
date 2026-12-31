package com.github.z3126.library.dto;

/**
 * 认证相关 DTO。
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(String username, String password, String displayName) {
    }

    public record LoginRequest(String username, String password) {
    }

    /** role 为追加字段（reader / admin），原有 id/username/displayName 保持不变。 */
    public record UserView(long id, String username, String displayName, String role) {
    }

    public record AuthResponse(String token, long expiresAt, UserView user) {
    }

    /** logout-all 响应：被撤销的令牌数量。 */
    public record LogoutAllResponse(long revoked) {
    }
}
