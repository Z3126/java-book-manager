package com.github.z3126.library.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.z3126.library.api.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 跨域访问控制（位于安全过滤链之前执行，对成功、错误与预检响应一致生效）。
 *
 * <p>允许的来源：本机任意端口的 Vite/静态预览（http://localhost:*、http://127.0.0.1:*）以及
 * 作品集页面 https://z3126.github.io 。其余 Origin（含 "null"）一律 403 JSON，不返回
 * Access-Control-Allow-Origin。认证使用 Authorization 头而非 Cookie，因此不下发
 * Access-Control-Allow-Credentials。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiCorsFilter extends OncePerRequestFilter {

    private static final Pattern LOCAL_ORIGIN = Pattern.compile("^http://(localhost|127\\.0\\.0\\.1)(?::(\\d{1,5}))?$");
    private static final String PAGES_ORIGIN = "https://z3126.github.io";
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "DELETE", "OPTIONS");
    private static final Set<String> ALLOWED_REQUEST_HEADERS = Set.of("authorization", "content-type", "accept");

    private final ObjectMapper objectMapper;

    public ApiCorsFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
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
        if (!isAllowedOrigin(origin)) {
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
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Authorization, Content-Type, Accept");
            response.setHeader(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600");
            // 预检直接应答，不进入鉴权与业务处理。
            response.setStatus(HttpServletResponse.SC_OK);
            return;
        }
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
        filterChain.doFilter(request, response);
    }

    static boolean isAllowedOrigin(String origin) {
        if (PAGES_ORIGIN.equals(origin)) {
            return true;
        }
        Matcher matcher = LOCAL_ORIGIN.matcher(origin);
        if (!matcher.matches()) {
            return false;
        }
        String port = matcher.group(2);
        if (port == null) {
            return true;
        }
        int value = Integer.parseInt(port);
        return value >= 1 && value <= 65535;
    }

    private void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(new ApiError(message)));
    }
}
