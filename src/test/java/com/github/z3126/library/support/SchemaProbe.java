package com.github.z3126.library.support;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;

/**
 * 跨数据库的表结构探测：只用 JDBC 标准元数据（DatabaseMetaData）判断索引与列是否存在。
 *
 * <p>测试里若直接写 {@code information_schema.indexes}（H2 专有）或 {@code information_schema.statistics}
 * （MySQL 专有），整套用例就只能在自己那一个数据库上跑。这里把取数方式收敛到 JDBC 标准接口上，
 * 之后新增的 schema 断言不必再关心底层是 H2 还是 MySQL。
 */
public final class SchemaProbe {

    private SchemaProbe() {}

    /** 表上是否存在指定索引（名称比较忽略大小写）。 */
    public static boolean hasIndex(DataSource ds, String table, String index) {
        try (Connection conn = ds.getConnection()) {
            for (String[] scope : scopes(conn)) {
                for (String variant : tableVariants(table)) {
                    try (ResultSet rs = conn.getMetaData().getIndexInfo(scope[0], scope[1], variant, false, false)) {
                        while (rs.next()) {
                            String name = rs.getString("INDEX_NAME");
                            if (name != null && name.equalsIgnoreCase(index)) {
                                return true;
                            }
                        }
                    } catch (SQLException unsupportedScope) {
                        // 不同驱动对 catalog/schema 取值要求不同，换下一组候选继续探测
                    }
                }
            }
            return false;
        } catch (SQLException e) {
            throw new IllegalStateException("读取索引元数据失败：" + table + "." + index, e);
        }
    }

    /** 表上是否存在指定列（名称比较忽略大小写）。 */
    public static boolean hasColumn(DataSource ds, String table, String column) {
        try (Connection conn = ds.getConnection()) {
            for (String[] scope : scopes(conn)) {
                for (String variant : tableVariants(table)) {
                    try (ResultSet rs = conn.getMetaData().getColumns(scope[0], scope[1], variant, null)) {
                        while (rs.next()) {
                            String name = rs.getString("COLUMN_NAME");
                            if (name != null && name.equalsIgnoreCase(column)) {
                                return true;
                            }
                        }
                    } catch (SQLException unsupportedScope) {
                        // 同上：候选范围不适用时继续下一步
                    }
                }
            }
            return false;
        } catch (SQLException e) {
            throw new IllegalStateException("读取列元数据失败：" + table + "." + column, e);
        }
    }

    /**
     * 按当前驱动支持的标识符引号返回名字（H2 是双引号，MySQL 是反引号）。
     *
     * <p>Flyway 建出的历史表用的是带引号的小写名字，裸写在不同库里会分别被折成大写或大小写不敏感，
     * 因此涉及该表的查询必须用本方法取引号，不能写死任何一方的符号。
     */
    public static String quoteIdentifier(DataSource ds, String identifier) {
        try (Connection conn = ds.getConnection()) {
            String quote = conn.getMetaData().getIdentifierQuoteString();
            if (quote == null || quote.isBlank()) {
                return identifier;
            }
            return quote + identifier + quote;
        } catch (SQLException e) {
            throw new IllegalStateException("读取标识符引号失败：" + identifier, e);
        }
    }

    /**
     * 迁移脚本以裸写法建表：H2 会折成大写、MySQL 保持小写，而元数据查询是按存储名精确匹配的，
     * 所以三个大小写变体都要试一遍。索引名/列名本身仍用忽略大小写比较。
     */
    private static List<String> tableVariants(String table) {
        List<String> variants = new ArrayList<>();
        variants.add(table);
        if (!table.equals(table.toLowerCase(Locale.ROOT))) {
            variants.add(table.toLowerCase(Locale.ROOT));
        }
        if (!table.equals(table.toUpperCase(Locale.ROOT))) {
            variants.add(table.toUpperCase(Locale.ROOT));
        }
        return variants;
    }

    private static List<String[]> scopes(Connection conn) {
        String catalog = null;
        String schema = null;
        try {
            catalog = conn.getCatalog();
        } catch (SQLException ignored) {
            // 部分驱动不支持 getCatalog，保持 null 由后续候选覆盖
        }
        try {
            schema = conn.getSchema();
        } catch (SQLException ignored) {
            // 同上
        }
        List<String[]> candidates = new ArrayList<>();
        candidates.add(new String[] {catalog, schema});
        candidates.add(new String[] {catalog, null});
        candidates.add(new String[] {null, schema});
        candidates.add(new String[] {null, null});
        return candidates;
    }
}
