package com.github.z3126.library;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.z3126.library.dao.BookDao;
import com.github.z3126.library.dao.BookDaoImpl;
import com.github.z3126.library.model.Book;

class LibraryConsoleTest {
    private static final String URL =
            "jdbc:h2:mem:console_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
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

    private String runLines(String... lines) {
        return runLinesWithExit(lines);
    }

    private String runLines(String[] lines, String... more) {
        String[] combined = new String[lines.length + more.length];
        System.arraycopy(lines, 0, combined, 0, lines.length);
        System.arraycopy(more, 0, combined, lines.length, more.length);
        return runLinesWithExit(combined);
    }

    private String runLinesWithExit(String[] lines) {
        String input = String.join("\n", lines) + "\n0\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        new LibraryConsole(dao, new BufferedReader(new StringReader(input)), out).run();
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static String[] addBookLines() {
        return new String[] {
            "1", "三体", "刘慈欣", "科幻", "978-7-5366-9293-0", "23.00", "3"
        };
    }

    @Test
    void addAndListBookThroughMenu() throws SQLException {
        String output = runLines(addBookLines(), "2");

        List<Book> books = dao.findAll();
        assertEquals(1, books.size());
        assertEquals("三体", books.get(0).getTitle());
        assertEquals("9787536692930", books.get(0).getIsbn());
        assertTrue(output.contains("录入成功"), output);
        assertTrue(output.contains("共 1 本"), output);
        assertTrue(output.contains("三体"), output);
    }

    @Test
    void invalidBookIsRejectedWithoutInserting() throws SQLException {
        String output = runLines("1", "   ", "刘慈欣", "科幻", "", "23.00", "3");

        assertTrue(dao.findAll().isEmpty());
        assertTrue(output.contains("书名不能为空"), output);
    }

    @Test
    void updateSearchAndDeleteBookThroughMenu() throws SQLException {
        runLines(addBookLines());

        String updateOutput = runLines(
                "4", "1", "", "", "", "", "28.50", "");
        Book updated = dao.findById(1).orElseThrow();
        assertEquals(0, new BigDecimal("28.50").compareTo(updated.getPrice()));
        assertEquals(3, updated.getStock());
        assertTrue(updateOutput.contains("修改成功"), updateOutput);

        String searchOutput = runLines("3", "科幻");
        assertTrue(searchOutput.contains("共找到 1 本"), searchOutput);
        assertTrue(searchOutput.contains("三体"), searchOutput);

        String cancelDelete = runLines("5", "1", "n");
        assertFalse(dao.findAll().isEmpty());
        assertTrue(cancelDelete.contains("已取消删除"), cancelDelete);

        String confirmedDelete = runLines("5", "1", "y");
        assertTrue(dao.findAll().isEmpty());
        assertTrue(confirmedDelete.contains("删除成功"), confirmedDelete);
    }
}
