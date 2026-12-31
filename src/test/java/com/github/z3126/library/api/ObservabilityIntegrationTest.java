package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.z3126.library.config.RequestIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P2-14 可观测性集成测试：
 * - X-Request-Id：合法回显、缺失生成 UUID、非法值清洗（不回显原始值、不进日志）、401/404 也带请求 ID；
 * - RequestIdFilter：链路执行期间 MDC 有 requestId，正常/异常结束都清理；日志行包含 requestId/method/path/status/durationMs，不含查询串；
 * - Actuator：health 公开且仅暴露 status；info/metrics 仅 ROLE_ADMIN（匿名 401、reader 403、admin 200）；其他端点未暴露。
 */
@ExtendWith(OutputCaptureExtension.class)
// 测试配置默认把业务包日志级别压到 WARN；这里只为本测试类打开请求日志的 INFO 级别以便断言日志内容。
@TestPropertySource(properties = "logging.level.com.github.z3126.library.config.RequestIdFilter=INFO")
class ObservabilityIntegrationTest extends ApiTestSupport {

    private static final String UUID_REGEX =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void requestIdHeaderIsEchoedForValidValuesAndReplacedForInvalidOnes() {
        // 合法：字母数字点下划线连字符，1–64 位，原样回显
        for (String valid : List.of("probe.abc-123_XYZ", "a", "a".repeat(64))) {
            Response r = call("GET", "/api/health", null, null, Map.of("X-Request-Id", valid));
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.header("X-Request-Id")).as("合法 X-Request-Id 应原样回显").isEqualTo(valid);
        }

        // 缺失：每次生成不同 UUID
        Response missing1 = get("/api/health", null);
        Response missing2 = get("/api/health", null);
        assertThat(missing1.header("X-Request-Id")).matches(UUID_REGEX);
        assertThat(missing2.header("X-Request-Id")).matches(UUID_REGEX).isNotEqualTo(missing1.header("X-Request-Id"));

        // 非法：空格、斜杠、分号、超长（65 位）、换行编码等一律替换为服务端 UUID，原始值既不回显也不进日志
        for (String invalid : List.of("bad id", "id/with/slash", "id;drop", "x".repeat(65), "id\"quote")) {
            Response r = call("GET", "/api/health", null, null, Map.of("X-Request-Id", invalid));
            assertThat(r.status()).isEqualTo(200);
            String assigned = r.header("X-Request-Id");
            assertThat(assigned).as("非法值 [%s] 不得被回显", invalid).isNotEqualTo(invalid).doesNotContain(invalid);
            assertThat(assigned).matches(UUID_REGEX);
            assertThat(UUID.fromString(assigned)).isNotNull();
        }

        // 401 与 404 响应同样带 X-Request-Id
        Response unauthorized = call("GET", "/api/auth/me", null, null, Map.of("X-Request-Id", "trace.401-check"));
        assertThat(unauthorized.status()).isEqualTo(401);
        assertThat(unauthorized.header("X-Request-Id")).isEqualTo("trace.401-check");
        // 未匹配路径需要已认证后才由 MVC 返回 404（匿名访问先被安全过滤器链拦截为 401）
        Registration user = registerFresh();
        Response notFound = call("GET", "/api/no-such-endpoint", user.token(), null, Map.of("X-Request-Id", "trace.404-check"));
        assertThat(notFound.status()).isEqualTo(404);
        assertThat(notFound.header("X-Request-Id")).isEqualTo("trace.404-check");
        assertThat(json(notFound).path("error").asText()).isNotBlank();
    }

    @Test
    void filterKeepsMdcDuringChainAndAlwaysCleansItUp() throws Exception {
        RequestIdFilter filter = new RequestIdFilter();

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/books");
        request.addHeader(RequestIdFilter.HEADER, "mdc.trace-01");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seen = new String[1];
        filter.doFilter(request, response, (req, res) -> seen[0] = MDC.get(RequestIdFilter.MDC_KEY));
        assertThat(seen[0]).as("链路执行期间 MDC 应携带 requestId").isEqualTo("mdc.trace-01");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("mdc.trace-01");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).as("正常结束后必须清理 MDC").isNull();

        // 下游抛异常：MDC 同样清理，响应头照常回传
        MockHttpServletRequest failing = new MockHttpServletRequest("GET", "/api/boom");
        failing.addHeader(RequestIdFilter.HEADER, "mdc.trace-02");
        MockHttpServletResponse failingResponse = new MockHttpServletResponse();
        assertThatThrownBy(() -> filter.doFilter(failing, failingResponse,
                (req, res) -> {
                    throw new IllegalStateException("boom");
                })).isInstanceOf(IllegalStateException.class);
        assertThat(failingResponse.getHeader(RequestIdFilter.HEADER)).isEqualTo("mdc.trace-02");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).as("异常结束后必须清理 MDC").isNull();

        // 缺失/非法请求头：生成 UUID 并写入 MDC
        MockHttpServletRequest invalid = new MockHttpServletRequest("GET", "/api/health");
        invalid.addHeader(RequestIdFilter.HEADER, "bad id\ninjected");
        MockHttpServletResponse invalidResponse = new MockHttpServletResponse();
        String[] generated = new String[1];
        filter.doFilter(invalid, invalidResponse, (req, res) -> generated[0] = MDC.get(RequestIdFilter.MDC_KEY));
        assertThat(generated[0]).matches(UUID_REGEX);
        assertThat(invalidResponse.getHeader(RequestIdFilter.HEADER)).isEqualTo(generated[0]);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void requestLogLineCarriesIdMethodPathStatusAndDurationWithoutQueryString(CapturedOutput output) {
        Response ok = call("GET", "/api/health", null, null, Map.of("X-Request-Id", "log.trace-001"));
        assertThat(ok.status()).isEqualTo(200);
        awaitOutput(output, "requestId=log.trace-001 method=GET path=/api/health status=200 durationMs=");

        // 未认证访问带敏感风格查询串的地址：日志只记录 path，不记录查询串
        Response denied = call("GET", "/api/books?page=1&q=secret-query-token", null, null,
                Map.of("X-Request-Id", "log.trace-002"));
        assertThat(denied.status()).isEqualTo(401);
        awaitOutput(output, "requestId=log.trace-002 method=GET path=/api/books status=401 durationMs=");
        assertThat(output.getOut()).doesNotContain("secret-query-token");

        // 非法请求 ID 的原始内容不会出现在日志里；对应的日志行使用服务端生成的 UUID
        Response invalid = call("GET", "/api/health", null, null, Map.of("X-Request-Id", "evil log entry"));
        String assigned = invalid.header("X-Request-Id");
        awaitOutput(output, "requestId=" + assigned + " method=GET path=/api/health status=200 durationMs=");
        assertThat(output.getOut()).doesNotContain("requestId=evil log entry");
    }

    @Test
    void actuatorHealthIsPublicWhileInfoAndMetricsRequireAdmin() {
        // health 公开，且只暴露聚合状态（不泄露组件细节）
        Response health = get("/actuator/health", null);
        assertThat(health.status()).isEqualTo(200);
        JsonNode healthBody = json(health);
        assertThat(healthBody.path("status").asText()).isEqualTo("UP");
        assertExactFields(healthBody, "status");
        assertThat(health.header("X-Request-Id")).isNotBlank();

        // 匿名：info / metrics 一律 401（不是 200，也不是 302 跳登录页）
        assertThat(get("/actuator/info", null).status()).isEqualTo(401);
        assertThat(get("/actuator/metrics", null).status()).isEqualTo(401);
        assertThat(get("/actuator/metrics/jvm.memory.used", null).status()).isEqualTo(401);

        // 普通 reader：403
        Registration reader = registerFresh();
        assertThat(get("/actuator/info", reader.token()).status()).isEqualTo(403);
        assertThat(get("/actuator/metrics", reader.token()).status()).isEqualTo(403);
        assertThat(get("/actuator/metrics/jvm.memory.used", reader.token()).status()).isEqualTo(403);

        // admin：info 200；metrics 列表非空；单项指标可读
        Registration admin = registerAdmin();
        Response info = get("/actuator/info", admin.token());
        assertThat(info.status()).as("admin 读取 /actuator/info：%s", info.body()).isEqualTo(200);
        assertThat(json(info).path("app").path("name").asText()).isEqualTo("reading-workspace");

        Response metrics = get("/actuator/metrics", admin.token());
        assertThat(metrics.status()).as("admin 读取 /actuator/metrics：%s", metrics.body()).isEqualTo(200);
        JsonNode names = json(metrics).path("names");
        assertThat(names.isArray()).isTrue();
        assertThat(names.size()).isPositive();

        Response metric = get("/actuator/metrics/jvm.memory.used", admin.token());
        assertThat(metric.status()).as("admin 读取单项指标：%s", metric.body()).isEqualTo(200);
        assertThat(json(metric).path("name").asText()).isEqualTo("jvm.memory.used");

        // 未纳入 exposure.include 的端点不对外暴露
        for (String hidden : List.of("/actuator/beans", "/actuator/env", "/actuator/configprops", "/actuator/heapdump")) {
            assertThat(get(hidden, admin.token()).status()).as("%s 不应对外暴露", hidden).isIn(401, 403, 404);
            assertThat(get(hidden, null).status()).as("%s 匿名不可访问", hidden).isIn(401, 403, 404);
        }
    }

    /** 请求日志在过滤器 finally 中写出，客户端拿到响应与日志落盘存在极短竞争，这里最多等 2 秒。 */
    private static void awaitOutput(CapturedOutput output, String expected) {
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            if (output.getOut().contains(expected)) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertThat(output.getOut()).as("日志中应出现：%s", expected).contains(expected);
    }
}
