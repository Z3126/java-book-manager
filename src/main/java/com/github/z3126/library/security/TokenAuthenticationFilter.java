package com.github.z3126.library.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 从 {@code Authorization: Bearer <token>} 解析用户并写入 SecurityContext。
 * 缺失、未知或过期的令牌都不会设置认证：受保护接口由安全链统一返回 401，
 * 公开接口（如 GET /api/ebooks）则按匿名继续。本类不加 @Component，由 SecurityConfig 装配到安全链。
 */
public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenService tokenService;

    public TokenAuthenticationFilter(TokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            if (!token.isEmpty() && !token.contains(" ")) {
                AuthUser user = tokenService.authenticate(token);
                if (user != null) {
                    List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                    // 保留历史 ROLE_USER，同时按数据库 role 列授予 ROLE_READER / ROLE_ADMIN。
                    authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + user.role().toUpperCase(Locale.ROOT)));
                    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                            user, null, authorities);
                    // 仅保存令牌哈希，供登出时定位并删除当前令牌（不把明文令牌放进上下文）。
                    authentication.setDetails(TokenService.sha256Hex(token));
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(authentication);
                    SecurityContextHolder.setContext(context);
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
