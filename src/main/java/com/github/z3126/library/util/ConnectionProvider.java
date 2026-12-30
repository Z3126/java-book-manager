package com.github.z3126.library.util;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 提供数据库连接。测试时可替换为内存数据库，正式运行时使用 DatabaseConfig。
 */
@FunctionalInterface
public interface ConnectionProvider {
    Connection getConnection() throws SQLException;
}
