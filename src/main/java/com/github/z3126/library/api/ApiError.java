package com.github.z3126.library.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * 统一错误响应体：始终包含中文 error 消息；字段校验失败时附带 fields。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String error, Map<String, String> fields) {

    public ApiError(String error) {
        this(error, null);
    }
}
