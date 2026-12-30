package com.github.z3126.library;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.github.z3126.library.dao.BookDao;
import com.github.z3126.library.model.Book;
import com.github.z3126.library.model.BookValidator;

/**
 * 控制台菜单：负责接收用户输入、调用 DAO 并展示结果。
 */
public class LibraryConsole {
    private static final String LINE = "------------------------------------------------------------";

    private final BookDao bookDao;
    private final BufferedReader input;
    private final PrintStream out;

    public LibraryConsole(BookDao bookDao, BufferedReader input, PrintStream out) {
        this.bookDao = bookDao;
        this.input = input;
        this.out = out;
    }

    public void run() {
        out.println("============================================================");
        out.println("                      图书信息管理系统");
        out.println("============================================================");
        try {
            out.println("数据库连接成功，当前共有 " + bookDao.findAll().size() + " 本图书。");
        } catch (SQLException e) {
            out.println("数据库连接失败：" + e.getMessage());
            out.println("请检查 db.properties，确认 MySQL 已启动并已执行 sql/schema.sql。");
            return;
        }

        boolean running = true;
        while (running) {
            printMenu();
            String choice = readLine("请选择操作：");
            if (choice == null) {
                out.println("\n输入结束，程序退出。");
                break;
            }
            try {
                switch (choice.trim()) {
                    case "1" -> handleAdd();
                    case "2" -> handleList();
                    case "3" -> handleSearch();
                    case "4" -> handleUpdate();
                    case "5" -> handleDelete();
                    case "0" -> {
                        running = false;
                        out.println("已退出，再见。");
                    }
                    default -> out.println("无效选项，请输入 0–5 的数字。");
                }
            } catch (EndOfInputException e) {
                out.println("\n输入结束，程序退出。");
                running = false;
            }
        }
    }

    private void printMenu() {
        out.println("\n" + LINE);
        out.println("1. 录入图书    2. 查看全部    3. 查询图书");
        out.println("4. 修改图书    5. 删除图书    0. 退出");
        out.println(LINE);
    }

    private void handleAdd() {
        out.println("\n--- 录入图书 ---");
        String title = requireLine("书名：");
        String author = requireLine("作者：");
        String category = requireLine("分类（留空默认为“其他”）：");
        String isbn = requireLine("ISBN（可选，可含连字符）：");
        String priceText = requireLine("价格（例如 59.80）：");
        String stockText = requireLine("库存数量：");
        try {
            Book book = new Book(title, author, category, isbn,
                    parsePrice(priceText), parseStock(stockText));
            BookValidator.normalizeAndValidate(book);
            int id = bookDao.insert(book);
            out.println("录入成功，图书编号：" + id);
        } catch (IllegalArgumentException e) {
            out.println("录入失败：" + e.getMessage());
        } catch (SQLException e) {
            reportSqlError("录入", e);
        }
    }

    private void handleList() {
        try {
            List<Book> books = bookDao.findAll();
            if (books.isEmpty()) {
                out.println("暂无图书记录，请先录入图书。");
                return;
            }
            out.println("\n共 " + books.size() + " 本图书：");
            printBooks(books);
        } catch (SQLException e) {
            reportSqlError("查询", e);
        }
    }

    private void handleSearch() {
        out.println("\n--- 查询图书 ---");
        String keyword = requireLine("请输入关键词（书名 / 作者 / 分类 / ISBN）：").trim();
        if (keyword.isEmpty()) {
            out.println("查询失败：关键词不能为空。");
            return;
        }
        try {
            List<Book> books = bookDao.search(keyword);
            if (books.isEmpty()) {
                out.println("未找到包含“" + keyword + "”的图书。");
                return;
            }
            out.println("共找到 " + books.size() + " 本匹配的图书：");
            printBooks(books);
        } catch (SQLException e) {
            reportSqlError("查询", e);
        }
    }

    private void handleUpdate() {
        out.println("\n--- 修改图书 ---");
        try {
            int id = parseId(requireLine("请输入要修改的图书编号："));
            Optional<Book> found = bookDao.findById(id);
            if (found.isEmpty()) {
                out.println("修改失败：没有编号为 " + id + " 的图书。");
                return;
            }
            Book old = found.get();
            out.println("当前信息：" + formatBook(old));
            out.println("提示：直接回车表示保留原值。");

            String title = keepOrReplace("书名", old.getTitle());
            String author = keepOrReplace("作者", old.getAuthor());
            String category = keepOrReplace("分类", old.getCategory());
            String isbn = keepOrReplace("ISBN", old.getIsbn() == null ? "未填写" : old.getIsbn());
            if (old.getIsbn() == null && "未填写".equals(isbn)) {
                isbn = null;
            }
            String priceText = keepOrReplace("价格", old.getPrice().toPlainString());
            String stockText = keepOrReplace("库存", String.valueOf(old.getStock()));

            Book updated = new Book(title, author, category, isbn,
                    parsePrice(priceText), parseStock(stockText));
            updated.setId(id);
            BookValidator.normalizeAndValidate(updated);

            if (bookDao.update(updated)) {
                out.println("修改成功。");
            } else {
                out.println("修改失败：该图书已不存在。");
            }
        } catch (IllegalArgumentException e) {
            out.println("修改失败：" + e.getMessage());
        } catch (SQLException e) {
            reportSqlError("修改", e);
        }
    }

    private void handleDelete() {
        out.println("\n--- 删除图书 ---");
        try {
            int id = parseId(requireLine("请输入要删除的图书编号："));
            Optional<Book> found = bookDao.findById(id);
            if (found.isEmpty()) {
                out.println("删除失败：没有编号为 " + id + " 的图书。");
                return;
            }
            Book book = found.get();
            out.println("待删除：" + formatBook(book));
            String answer = requireLine("确认删除《" + book.getTitle() + "》吗？(y/N)：").trim();
            if (!answer.equalsIgnoreCase("y") && !answer.equalsIgnoreCase("yes")) {
                out.println("已取消删除。");
                return;
            }
            if (bookDao.delete(id)) {
                out.println("删除成功，已移除《" + book.getTitle() + "》。");
            } else {
                out.println("删除失败：该图书已不存在。");
            }
        } catch (IllegalArgumentException e) {
            out.println("删除失败：" + e.getMessage());
        } catch (SQLException e) {
            reportSqlError("删除", e);
        }
    }

    private void printBooks(List<Book> books) {
        for (Book book : books) {
            out.println(formatBook(book));
        }
    }

    private static String formatBook(Book book) {
        return "【编号 " + book.getId() + "】《" + book.getTitle() + "》 作者：" + book.getAuthor()
                + " | 分类：" + book.getCategory()
                + " | ISBN：" + (book.getIsbn() == null ? "未填写" : book.getIsbn())
                + " | 价格：￥" + book.getPrice().toPlainString()
                + " | 库存：" + book.getStock();
    }

    private int parseId(String text) {
        try {
            int id = Integer.parseInt(text.trim());
            if (id <= 0) {
                throw new NumberFormatException("not positive");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("图书编号应为正整数");
        }
    }

    private static BigDecimal parsePrice(String text) {
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("价格格式不正确，请输入数字，例如 59.80");
        }
    }

    private static int parseStock(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("库存应为整数，例如 3");
        }
    }

    private String keepOrReplace(String label, String current) {
        String value = requireLine(label + " [" + current + "]：");
        return value.isBlank() ? current : value;
    }

    private void reportSqlError(String action, SQLException e) {
        String state = e.getSQLState();
        if (e.getErrorCode() == 1062 || e.getErrorCode() == 23505
                || (state != null && state.startsWith("23"))) {
            out.println(action + "失败：ISBN 已存在或数据违反约束，请检查后重试。");
        } else {
            out.println(action + "失败：数据库操作出错（SQLState " + state + "）：" + e.getMessage());
        }
    }

    private String readLine(String prompt) {
        out.print(prompt);
        out.flush();
        try {
            return input.readLine();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String requireLine(String prompt) {
        String line = readLine(prompt);
        if (line == null) {
            throw new EndOfInputException();
        }
        return line;
    }

    private static final class EndOfInputException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
