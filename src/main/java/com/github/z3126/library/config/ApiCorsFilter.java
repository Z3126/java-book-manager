package com.github.z3126.library.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.z3126.library.api.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 跨域访问控制（位于安全过滤链之前执行，对成功、错误与预检响应一致生效）。
 *
 * <p>允许的来源由 {@code app.cors.allowed-origins}（逗号分隔的精确 Origin，环境变量
 * {@code APP_CORS_ALLOWED_ORIGINS}）配置；默认仅本地开发端口与作品集页面。其余 Origin
 * （含 "null"）一律 403 JSON，不返回 Access-Control-Allow-Origin。认证使用 Authorization 头而非 Cookie，因此不下发
 * Access-Control-Allow-Credentials。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiCorsFilter extends OncePerRequestFilter {

    private static final String DEFAULT_ALLOWED_ORIGINS =
            "http://localhost:5173,http://localhost:3000,http://localhost,http://localhost:8080,"
                    + "http://127.0.0.1:5500,http://127.0.0.1:8080,http://127.0.0.1,https://z3126.github.io";
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "DELETE", "OPTIONS");
    private static final Set<String> ALLOWED_REQUEST_HEADERS = Set.of("authorization", "content-type", "accept", "if-match");

    private final ObjectMapper objectMapper;
    private final Set<String> allowedOrigins;

    public ApiCorsFilter(ObjectMapper objectMapper,
                         @Value("${app.cors.allowed-origins:" + DEFAULT_ALLOWED_ORIGINS + "}") String allowedOrigins) {
        this.objectMapper = objectMapper;
        this.allowedOrigins = parseAllowedOrigins(allowedOrigins);
    }

    private static Set<String> parseAllowedOrigins(String configured) {
        Set<String> parsed = new LinkedHashSet<>();
        if (configured == null || configured.isBlank()) {
            return Set.of();
        }
        for (String raw : Arrays.asList(configured.split(","))) {
            String origin = raw.trim();
            if (origin.isEmpty()) {
                continue;
            }
            boolean schemeOk = origin.startsWith("https://") || origin.startsWith("http://");
            if (!schemeOk || origin.contains("*") || origin.endsWith("/")
                    || origin.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("app.cors.allowed-origins 含非法来源: " + origin);
            }
            parsed.add(origin);
        }
        return Set.copyOf(parsed);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);
        if (!allowedOrigins.contains(origin)) {
            reject(response, "不允许的跨域来源");
            return;
        }
        boolean preflight = HttpMethod.OPTIONS.matches(request.getMethod())
                && request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD) != null;
        if (preflight) {
            String requestedMethod = request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD)
                    .trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_METHODS.contains(requestedMethod)) {
                reject(response, "不允许的跨域请求方法");
                return;
            }
            String requestedHeaders = request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS);
            if (requestedHeaders != null && !requestedHeaders.isBlank()) {
                for (String raw : requestedHeaders.split(",")) {
                    String name = raw.trim().toLowerCase(Locale.ROOT);
                    if (!name.isEmpty() && !ALLOWED_REQUEST_HEADERS.contains(name)) {
                        reject(response, "不允许的跨域请求头");
                        return;
                    }
                }
            }
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET, POST, PUT, DELETE, OPTIONS");
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Authorization, Content-Type, Accept, If-Match");
            response.setHeader(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600");
            // 预检直接应答，不进入鉴权与业务处理。
            response.setStatus(HttpServletResponse.SC_OK);
            return;
        }
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
        response.setHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "ETag, Retry-After, X-Request-Id");
        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(new ApiError(message)));
    }
}
