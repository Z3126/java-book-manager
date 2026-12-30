package com.github.z3126.library.security;

/**
 * 已认证用户在 SecurityContext 中的主体。
 */
public record AuthUser(long id, String username, String displayName) {
}
