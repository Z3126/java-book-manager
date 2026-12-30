package com.github.z3126.library;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * 阅读工作台后端入口：Spring Boot REST + JDBC。
 * 原控制台入口 {@link Main} 与馆藏 DAO 保持不变，仍可独立运行。
 * 本服务不使用表单登录或自动生成的默认用户，因此排除 UserDetailsServiceAutoConfiguration，
 * 避免启动日志里出现与业务无关的随机生成口令。
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class ReadingWorkspaceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReadingWorkspaceApplication.class, args);
    }
}
