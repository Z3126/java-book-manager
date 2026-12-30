package com.github.z3126.library.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.github.z3126.library.model.Book;
import com.github.z3126.library.util.ConnectionProvider;
import com.github.z3126.library.util.DatabaseConfig;

/**
 * 使用 JDBC 操作 books 表。所有变量都通过 PreparedStatement 绑定，避免 SQL 注入。
 */
public class BookDaoImpl implements BookDao {
    private static final String COLUMNS =
            "id, title, author, category, isbn, price, stock";
    private static final String INSERT_SQL =
            "INSERT INTO books (title, author, category, isbn, price, stock) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_SQL =
            "UPDATE books SET title = ?, author = ?, category = ?, isbn = ?, price = ?, stock = ? WHERE id = ?";
    private static final String FIND_BY_ID_SQL =
            "SELECT " + COLUMNS + " FROM books WHERE id = ?";
    private static final String FIND_ALL_SQL =
            "SELECT " + COLUMNS + " FROM books ORDER BY id ASC";
    private static final String SEARCH_SQL =
            "SELECT " + COLUMNS + " FROM books "
            + "WHERE LOWER(title) LIKE LOWER(?) ESCAPE '!' "
            + "OR LOWER(author) LIKE LOWER(?) ESCAPE '!' "
            + "OR LOWER(category) LIKE LOWER(?) ESCAPE '!' "
            + "OR LOWER(COALESCE(isbn, '')) LIKE LOWER(?) ESCAPE '!' "
            + "ORDER BY id ASC";
    private static final String DELETE_SQL = "DELETE FROM books WHERE id = ?";

    private final ConnectionProvider connectionProvider;

    public BookDaoImpl() {
        this(DatabaseConfig::getConnection);
    }

    public BookDaoImpl(ConnectionProvider connectionProvider) {
        this.connectionProvider = connectionProvider;
    }

    @Override
    public int insert(Book book) throws SQLException {
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS)) {
            bindBook(statement, book, 1);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("新增失败：数据库没有返回图书编号");
                }
                return keys.getInt(1);
            }
        }
    }

    @Override
    public Optional<Book> findById(int id) throws SQLException {
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(FIND_BY_ID_SQL)) {
            statement.setInt(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    @Override
    public List<Book> findAll() throws SQLException {
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(FIND_ALL_SQL);
             ResultSet rs = statement.executeQuery()) {
            return mapRows(rs);
        }
    }

    @Override
    public List<Book> search(String keyword) throws SQLException {
        String pattern = "%" + escapeLike(keyword.trim()) + "%";
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(SEARCH_SQL)) {
            for (int i = 1; i <= 4; i++) {
                statement.setString(i, pattern);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return mapRows(rs);
            }
        }
    }

    @Override
    public boolean update(Book book) throws SQLException {
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(UPDATE_SQL)) {
            bindBook(statement, book, 1);
            statement.setInt(7, book.getId());
            return statement.executeUpdate() > 0;
        }
    }

    @Override
    public boolean delete(int id) throws SQLException {
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(DELETE_SQL)) {
            statement.setInt(1, id);
            return statement.executeUpdate() > 0;
        }
    }

    private static void bindBook(PreparedStatement statement, Book book, int start)
            throws SQLException {
        statement.setString(start, book.getTitle());
        statement.setString(start + 1, book.getAuthor());
        statement.setString(start + 2, book.getCategory());
        if (book.getIsbn() == null) {
            statement.setNull(start + 3, Types.VARCHAR);
        } else {
            statement.setString(start + 3, book.getIsbn());
        }
        statement.setBigDecimal(start + 4, book.getPrice());
        statement.setInt(start + 5, book.getStock());
    }

    private static List<Book> mapRows(ResultSet rs) throws SQLException {
        List<Book> books = new ArrayList<>();
        while (rs.next()) {
            books.add(mapRow(rs));
        }
        return books;
    }

    private static Book mapRow(ResultSet rs) throws SQLException {
        Book book = new Book();
        book.setId(rs.getInt("id"));
        book.setTitle(rs.getString("title"));
        book.setAuthor(rs.getString("author"));
        book.setCategory(rs.getString("category"));
        book.setIsbn(rs.getString("isbn"));
        book.setPrice(rs.getBigDecimal("price"));
        book.setStock(rs.getInt("stock"));
        return book;
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
