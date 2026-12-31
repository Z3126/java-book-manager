package com.github.z3126.library.api;

/**
 * 触发限流（HTTP 429）：携带需等待的秒数，由全局异常处理写入 Retry-After 响应头与 JSON 字段。
 */
public class RateLimitException extends RuntimeException {

    private final long retryAfterSeconds;

    public RateLimitException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
