package com.github.z3126.library.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.z3126.library.api.ApiError;
import com.github.z3126.library.security.TokenAuthenticationFilter;
import com.github.z3126.library.security.TokenService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 无状态安全配置：Bearer 令牌、无 Cookie/Session、关闭 CSRF。
 * CORS 与安全响应头由前置的专用过滤器（ApiCorsFilter / SecurityHeadersFilter）统一处理，
 * 这里关闭 Spring Security 自带的 headers/cors，避免重复与默认的纯文本 403。
 */
@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, TokenService tokenService,
                                                      ObjectMapper objectMapper) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/health", "/api/ebooks").permitAll()
                        // OpenAPI 文档与接口说明公开只读；Swagger UI 仅用于本地/演示，不暴露任何数据写能力。
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**",
                                "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        // 可观测性边界：health 公开（仅聚合状态，不展示细节）；info/metrics 仅 ROLE_ADMIN。
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/metrics", "/actuator/metrics/**", "/actuator/info").hasRole("ADMIN")
                        // 馆藏目录写操作仅管理员（ROLE_ADMIN，来自 users.role=admin）；读操作仍要求登录。
                        .requestMatchers(HttpMethod.POST, "/api/catalog/books").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/catalog/books/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/catalog/books/**").hasRole("ADMIN")
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, ex1) ->
                                writeError(response, objectMapper, HttpServletResponse.SC_UNAUTHORIZED,
                                        "未登录或登录已过期，请先登录"))
                        .accessDeniedHandler((request, response, ex2) ->
                                writeError(response, objectMapper, HttpServletResponse.SC_FORBIDDEN,
                                        "没有访问该资源的权限")))
                .addFilterBefore(new TokenAuthenticationFilter(tokenService), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void writeError(HttpServletResponse response, ObjectMapper objectMapper, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (status == HttpServletResponse.SC_UNAUTHORIZED) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.getWriter().write(objectMapper.writeValueAsString(new ApiError(message)));
    }
}
