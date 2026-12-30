package com.github.z3126.library.api;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 兜底的 /error 路由：当容器把错误转发到这里时，同样输出统一的中文错误 JSON，
 * 不暴露堆栈、异常类名或服务器版本。
 */
@RestController
public class ApiErrorController implements ErrorController {

    @RequestMapping("/error")
    public ResponseEntity<ApiError> handle(HttpServletRequest request) {
        Object statusAttribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int statusCode = statusAttribute instanceof Integer code ? code : 500;
        HttpStatus status = HttpStatus.resolve(statusCode);
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String message = switch (status) {
            case BAD_REQUEST -> "请求格式不正确";
            case UNAUTHORIZED -> "未登录或登录已过期，请先登录";
            case FORBIDDEN -> "没有访问该资源的权限";
            case NOT_FOUND -> "接口或资源不存在";
            case METHOD_NOT_ALLOWED -> "请求方法不受支持";
            case UNSUPPORTED_MEDIA_TYPE -> "不支持的请求内容类型，请使用 application/json";
            default -> status.is5xxServerError() ? "服务器内部错误，请稍后重试" : "请求处理失败";
        };
        return ResponseEntity.status(status).body(new ApiError(message));
    }
}
