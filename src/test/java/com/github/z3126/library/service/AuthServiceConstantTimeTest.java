package com.github.z3126.library.service;

import com.github.z3126.library.api.ApiException;
import com.github.z3126.library.dto.AuthDtos.LoginRequest;
import com.github.z3126.library.security.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 未知用户名也必须执行一次 BCrypt 比对，避免通过响应时间枚举账号。
 */
class AuthServiceConstantTimeTest {

    @Test
    void unknownUsernameStillRunsOneBcryptMatch() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:constant_time_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE users (id BIGINT PRIMARY KEY, username VARCHAR(20), username_lower VARCHAR(20), display_name VARCHAR(30), "
                + "password_hash VARCHAR(100), role VARCHAR(16))");

        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches(anyString(), anyString())).thenReturn(false);
        LoginRateLimiter loginLimiter = mock(LoginRateLimiter.class);
        when(loginLimiter.retryAfterSeconds(anyString(), anyString())).thenReturn(0L);
        RequestRateLimiter requestLimiter = mock(RequestRateLimiter.class);
        when(requestLimiter.consumeIpLogin(anyString())).thenReturn(0L);
        AuthService service = new AuthService(jdbc, encoder, mock(TokenService.class), loginLimiter, requestLimiter);

        assertThatThrownBy(() -> service.login(new LoginRequest("ghost", "Whatever1!"), "10.0.0.1"))
                .isInstanceOf(ApiException.class);
        verify(encoder).matches(eq("Whatever1!"), anyString());
    }
}
