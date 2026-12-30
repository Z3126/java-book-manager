package com.github.z3126.library.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.z3126.library.model.Book;
import com.github.z3126.library.model.BookValidator;

class BookDaoImplTest {

    private static final String URL =
            "jdbc:h2:mem:library_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    private BookDao dao;

    @BeforeEach
    void resetSchema() throws SQLException {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS books");
            statement.execute("""
                    CREATE TABLE books (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        title VARCHAR(100) NOT NULL,
                        author VARCHAR(60) NOT NULL,
                        category VARCHAR(30) NOT NULL,
                        isbn VARCHAR(20),
                        price DECIMAL(8,2) NOT NULL,
                        stock INT NOT NULL,
                        CONSTRAINT uk_books_isbn UNIQUE (isbn),
                        CONSTRAINT chk_books_price CHECK (price >= 0),
                        CONSTRAINT chk_books_stock CHECK (stock >= 0)
                    )
                    """);
        }
        dao = new BookDaoImpl(() -> DriverManager.getConnection(URL, "sa", ""));
    }

    private static Book newBook(String title, String isbn) {
        return newBook(title, isbn, "计算机");
    }

    private static Book newBook(String title, String isbn, String category) {
        Book book = new Book(title, "测试作者", category, isbn, new BigDecimal("59.80"), 2);
        BookValidator.normalizeAndValidate(book);
        return book;
    }

    @Test
    void insertAssignsGeneratedIdAndFindByIdReturnsAllFields() throws SQLException {
        int id = dao.insert(newBook("Java 程序设计", "9787111213826"));

        Book saved = dao.findById(id).orElseThrow();

        assertTrue(id > 0);
        assertEquals("Java 程序设计", saved.getTitle());
        assertEquals("测试作者", saved.getAuthor());
        assertEquals("计算机", saved.getCategory());
        assertEquals("9787111213826", saved.getIsbn());
        assertEquals(0, new BigDecimal("59.80").compareTo(saved.getPrice()));
        assertEquals(2, saved.getStock());
    }

    @Test
    void multipleBooksCanOmitIsbn() throws SQLException {
        dao.insert(newBook("第一本", null));
        dao.insert(newBook("第二本", null));

        dao.insert(newBook("第三本", null));

        assertEquals(3, dao.findAll().size());
    }

    @Test
    void duplicateRealIsbnIsRejectedByDatabase() throws SQLException {
        dao.insert(newBook("原书", "9787111213826"));

        SQLException error = assertThrows(SQLException.class,
                () -> dao.insert(newBook("重复 ISBN", "9787111213826")));

        assertTrue(error.getSQLState().startsWith("23"), "应触发数据库唯一约束: " + error);
    }

    @Test
    void findAllReturnsBooksOrderedById() throws SQLException {
        dao.insert(newBook("Java 程序设计", "9787111213826"));
        dao.insert(newBook("数据库系统概论", "9787040406641"));

        List<Book> books = dao.findAll();

        assertEquals(2, books.size());
        assertEquals("Java 程序设计", books.get(0).getTitle());
        assertEquals("数据库系统概论", books.get(1).getTitle());
    }

    @Test
    void searchMatchesAnyKeywordFieldAndTreatsWildcardsLiterally() throws SQLException {
        dao.insert(newBook("Java 程序设计", "9787111213826", "编程"));
        dao.insert(newBook("数据库系统概论", "9787040406641", "数据库"));
        dao.insert(newBook("网页入门", "9787000000001", "前端"));

        assertEquals(List.of("Java 程序设计"), titles(dao.search("java")));
        assertEquals(List.of("数据库系统概论"), titles(dao.search("概论")));
        assertEquals(List.of("数据库系统概论"), titles(dao.search("9787040")));
        assertEquals(List.of("网页入门"), titles(dao.search("前端")));
        assertTrue(dao.search("%").isEmpty(), "百分号应作为普通字符搜索");
        assertTrue(dao.search("不存在的关键词").isEmpty());
    }

    @Test
    void updateChangesFieldsAndReportsMissingId() throws SQLException {
        int id = dao.insert(newBook("旧书名", "9787111213826"));
        Book changed = new Book("新书名", "新作者", "数据库", "9787040406641",
                new BigDecimal("88.00"), 9);
        changed.setId(id);
        BookValidator.normalizeAndValidate(changed);

        boolean updated = dao.update(changed);

        assertTrue(updated);
        Book saved = dao.findById(id).orElseThrow();
        assertEquals("新书名", saved.getTitle());
        assertEquals("新作者", saved.getAuthor());
        assertEquals("数据库", saved.getCategory());
        assertEquals(9, saved.getStock());
        assertFalse(dao.update(changedWithId(id + 999)));
    }

    @Test
    void deleteRemovesBookAndReportsMissingId() throws SQLException {
        int id = dao.insert(newBook("待删除", "9787111213826"));

        assertTrue(dao.delete(id));
        assertTrue(dao.findById(id).isEmpty());
        assertFalse(dao.delete(id));
        assertFalse(dao.delete(-1));
    }

    private static Book changedWithId(int id) {
        Book book = newBook("不存在", null);
        book.setId(id);
        return book;
    }

    private static List<String> titles(List<Book> books) {
        return books.stream().map(Book::getTitle).toList();
    }
}
