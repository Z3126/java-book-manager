package com.github.z3126.library.api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CORS 白名单必须来自配置：允许自定义来源，同时不再默认放行 localhost 任意端口。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.cors.allowed-origins=https://reader.example",
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:reading_workspace_cors_custom;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class CorsConfigIntegrationTest extends ApiTestSupport {

    @Test
    void configuredOriginIsAllowedAndHardCodedDefaultsAreNoLongerImplicit() {
        Response allowed = call("GET", "/api/health", null, null, Map.of("Origin", "https://reader.example"));
        assertThat(allowed.status()).as(allowed.body()).isEqualTo(200);
        assertThat(allowed.header("Access-Control-Allow-Origin")).isEqualTo("https://reader.example");
        assertThat(allowed.header("Access-Control-Expose-Headers"))
                .as("浏览器端需要能读取版本、限流与请求追踪响应头")
                .containsIgnoringCase("ETag").containsIgnoringCase("Retry-After").containsIgnoringCase("X-Request-Id");

        Response rejected = call("GET", "/api/health", null, null, Map.of("Origin", "http://localhost:5173"));
        assertError(rejected, 403);
        assertThat(rejected.header("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void preflightAllowsIfMatchHeaderForOptimisticLocking() {
        Response preflight = call("OPTIONS", "/api/books/any", null, null, Map.of(
                "Origin", "https://reader.example",
                "Access-Control-Request-Method", "PUT",
                "Access-Control-Request-Headers", "authorization, content-type, if-match"));
        assertThat(preflight.status()).as(preflight.body()).isEqualTo(200);
        assertThat(preflight.header("Access-Control-Allow-Origin")).isEqualTo("https://reader.example");
        assertThat(preflight.header("Access-Control-Allow-Headers")).containsIgnoringCase("If-Match");
    }
}
