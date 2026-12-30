package com.github.z3126.library.util;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * 读取数据库连接配置，优先级：JVM 参数 > 环境变量 > db.properties > 默认值。
 */
public final class DatabaseConfig {
    public static final String DEFAULT_URL =
            "jdbc:mysql://localhost:3306/library_db"
            + "?useUnicode=true&characterEncoding=UTF-8"
            + "&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";

    public record Config(String url, String username, String password) {
    }

    private DatabaseConfig() {
    }

    public static Config load() {
        Properties file = new Properties();
        String configPath = System.getProperty("db.config");
        if (configPath == null || configPath.isBlank()) {
            configPath = System.getenv("DB_CONFIG");
        }
        if (configPath == null || configPath.isBlank()) {
            configPath = "db.properties";
        }
        Path path = Paths.get(configPath);
        if (Files.isRegularFile(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                file.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("读取数据库配置文件失败：" + path.toAbsolutePath(), e);
            }
        }

        String url = pick("db.url", file.getProperty("db.url"), "DB_URL", DEFAULT_URL);
        String username = pick("db.username", file.getProperty("db.username"), "DB_USERNAME", "root");
        String password = pick("db.password", file.getProperty("db.password"), "DB_PASSWORD", "");
        return new Config(url, username, password);
    }

    public static Connection getConnection() throws SQLException {
        Config config = load();
        return DriverManager.getConnection(config.url(), config.username(), config.password());
    }

    private static String pick(String property, String fromFile, String env, String fallback) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            value = System.getenv(env);
        }
        if (value == null || value.isBlank()) {
            value = fromFile;
        }
        return value == null || value.isBlank() ? fallback : value;
    }
}
