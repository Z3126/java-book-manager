package com.github.z3126.library.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录失败限流器的确定性单元测试：注入可调时钟，覆盖窗口边界、锁定剩余秒数、成功后清除、用户名/IP 隔离。
 */
class LoginRateLimiterTest {

    /** 可手动拨动的时钟。 */
    private static final class MutableClock extends Clock {
        private long millis;

        MutableClock(long millis) {
            this.millis = millis;
        }

        void advanceMillis(long delta) {
            millis += delta;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public long millis() {
            return millis;
        }
    }

    private static final long WINDOW = 900L;
    private static final long T0 = 1_700_000_000_000L;

    private JdbcTemplate jdbc;
    private MutableClock clock;
    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:ratelimit_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE login_attempts (username_lower VARCHAR(20) NOT NULL, client_ip VARCHAR(45) NOT NULL, "
                + "failed_count INT NOT NULL, window_started_at BIGINT NOT NULL, locked_until BIGINT NULL, "
                + "PRIMARY KEY (username_lower, client_ip))");
        clock = new MutableClock(T0);
        limiter = new LoginRateLimiter(jdbc, clock, WINDOW, 5);
    }

    private int rowCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM login_attempts", Integer.class);
    }

    @Test
    void fifthFailureLocksUntilWindowEndAndSixthAttemptReportsRemainingSeconds() {
        for (int i = 1; i <= 4; i++) {
            assertThat(limiter.retryAfterSeconds("Alice", "10.0.0.1")).as("第 %d 次失败前未锁定", i).isZero();
            limiter.recordFailure("  ALICE ", "10.0.0.1");
        }
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).as("4 次失败后仍未锁定").isZero();

        limiter.recordFailure("alice", "10.0.0.1"); // 第 5 次失败：达到上限，锁定到窗口结束
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isEqualTo(900L);
        assertThat(jdbc.queryForObject("SELECT failed_count FROM login_attempts WHERE username_lower = 'alice' AND client_ip = '10.0.0.1'", Integer.class))
                .isEqualTo(5);

        clock.advanceMillis(899_001L); // 剩余 999ms，向上取整为 1 秒
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isEqualTo(1L);

        clock.advanceMillis(999L); // 正好到达窗口末尾：窗口已结束
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isZero();
        assertThat(rowCount()).as("过期记录在读取时被清理").isZero();

        // 新窗口重新计数：再失败一次不会立即锁定
        limiter.recordFailure("alice", "10.0.0.1");
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isZero();
        assertThat(jdbc.queryForObject("SELECT failed_count FROM login_attempts WHERE username_lower = 'alice'", Integer.class)).isEqualTo(1);
    }

    @Test
    void successClearsOnlyThatUsernameAndIpKey() {
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("alice", "10.0.0.1");
        }
        limiter.recordFailure("bob", "10.0.0.1");
        assertThat(rowCount()).isEqualTo(2);

        limiter.clear(" ALICE ", "10.0.0.1");
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_attempts WHERE username_lower = 'alice'", Integer.class)).isZero();
        // bob 的记录不受影响
        assertThat(jdbc.queryForObject("SELECT failed_count FROM login_attempts WHERE username_lower = 'bob'", Integer.class)).isEqualTo(1);

        // 清除后重新计数：连续 4 次失败仍然不锁定
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("alice", "10.0.0.1");
        }
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isZero();
    }

    @Test
    void differentIpOrDifferentUsernameAreIsolated() {
        for (int i = 0; i < 5; i++) {
            limiter.recordFailure("alice", "10.0.0.1");
        }
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isEqualTo(900L);

        // 同用户名、不同 IP：不受影响
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.2")).isZero();
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("alice", "10.0.0.2");
        }
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.2")).as("另一个 IP 独立计数").isZero();

        // 同 IP、不同用户名：不受影响
        assertThat(limiter.retryAfterSeconds("carol", "10.0.0.1")).isZero();
        limiter.recordFailure("carol", "10.0.0.1");
        assertThat(limiter.retryAfterSeconds("carol", "10.0.0.1")).isZero();
        assertThat(rowCount()).isEqualTo(3);

        // 用户名大小写与首尾空格归一为同一个键
        assertThat(limiter.retryAfterSeconds("ALICE ", "10.0.0.1")).isEqualTo(900L);
    }

    @Test
    void expiredWindowRestartsCountingOnNextFailure() {
        for (int i = 0; i < 5; i++) {
            limiter.recordFailure("alice", "10.0.0.1");
        }
        clock.advanceMillis(WINDOW * 1000L + 1); // 窗口结束 1ms 后又有一次失败
        limiter.recordFailure("alice", "10.0.0.1");
        assertThat(limiter.retryAfterSeconds("alice", "10.0.0.1")).isZero();
        assertThat(jdbc.queryForObject("SELECT failed_count FROM login_attempts WHERE username_lower = 'alice' AND client_ip = '10.0.0.1'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT window_started_at FROM login_attempts WHERE username_lower = 'alice' AND client_ip = '10.0.0.1'", Long.class))
                .isEqualTo(T0 + WINDOW * 1000L + 1);
    }
}
