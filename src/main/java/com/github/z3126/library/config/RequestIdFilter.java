package com.github.z3126.library.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求链路追踪过滤器（最先执行，覆盖安全过滤器链返回的 401/403 与异常响应）：
 * - 客户端可传 X-Request-Id（仅接受 1–64 位字母、数字、点、下划线、连字符），合法则沿用，否则生成 UUID；
 * 非法或缺失时不会把原始值写入响应或日志（防止日志注入/响应头注入）；
 * - 同一 ID 写入响应头 X-Request-Id 与日志 MDC（键 requestId），日志格式 %X{requestId:-} 输出；
 * - 请求结束记录 requestId/method/path/status/durationMs，并在 finally 中清理 MDC，避免线程复用污染。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    private static final Pattern VALID_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    /** 合法则原样返回，否则返回 null（调用方应生成新 UUID）。 */
    public static String sanitize(String raw) {
        return raw != null && VALID_ID.matcher(raw).matches() ? raw : null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = sanitize(request.getHeader(HEADER));
        String requestId = incoming != null ? incoming : UUID.randomUUID().toString();
        long startNanos = System.nanoTime();
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            // 只记录路径，不记录查询串与请求头，避免令牌等敏感信息进入日志。
            log.info("requestId={} method={} path={} status={} durationMs={}",
                    requestId, request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs);
            MDC.remove(MDC_KEY);
        }
    }
}
