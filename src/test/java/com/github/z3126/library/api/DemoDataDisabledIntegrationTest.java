package com.github.z3126.library.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * app.demo-data.enabled=false 时的独立上下文（独立内存库）：不创建 demo 账户与示例数据，注册/登录/个人书架照常可用。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:reading_workspace_demo_disabled;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class DemoDataDisabledIntegrationTest extends ApiTestSupport {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void demoInitializerIsNotRegisteredAndNoDemoDataIsCreated() {
        assertThat(applicationContext.containsBean("demoDataInitializer"))
                .as("enabled=false 时不注册演示数据初始化器").isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reader_books", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_tokens", Integer.class)).isZero();

        // demo 账户不存在：无法登录
        assertError(post("/api/auth/login", null, Map.of("username", "demo", "password", "demo1234")), 401);

        // 新注册不受影响
        Registration user = registerFresh();
        assertThat(json(get("/api/auth/me", user.token())).path("role").asText()).isEqualTo("reader");
        assertThat(json(get("/api/books", user.token()))).isEmpty();
        Response login = post("/api/auth/login", null, Map.of("username", user.username(), "password", DEFAULT_PASSWORD));
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(1);
    }
}
