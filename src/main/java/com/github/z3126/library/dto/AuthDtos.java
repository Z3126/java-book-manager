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

    public record UserView(long id, String username, String displayName) {
    }

    public record AuthResponse(String token, long expiresAt, UserView user) {
    }
}
