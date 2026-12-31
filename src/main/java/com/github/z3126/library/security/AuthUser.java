package com.github.z3126.library.security;

/**
 * 已认证用户在 SecurityContext 中的主体。role 取值 reader / admin。
 */
public record AuthUser(long id, String username, String displayName, String role) {

    public static final String ROLE_READER = "reader";
    public static final String ROLE_ADMIN = "admin";

    public boolean isAdmin() {
        return ROLE_ADMIN.equals(role);
    }
}
