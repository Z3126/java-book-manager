package com.github.z3126.library.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

/**
 * 统一在写入数据库之前检查并整理图书信息。
 */
public final class BookValidator {
    private static final Pattern ISBN_10 = Pattern.compile("\\d{9}[\\dX]");
    private static final Pattern ISBN_13 = Pattern.compile("\\d{13}");
    private static final BigDecimal MAX_PRICE = new BigDecimal("999999.99");

    private BookValidator() {
    }

    public static void normalizeAndValidate(Book book) {
        if (book == null) {
            throw new IllegalArgumentException("图书信息不能为空");
        }

        String title = book.getTitle() == null ? "" : book.getTitle().trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("书名不能为空");
        }
        if (title.length() > 100) {
            throw new IllegalArgumentException("书名不能超过 100 个字符");
        }

        String author = book.getAuthor() == null ? "" : book.getAuthor().trim();
        if (author.isEmpty()) {
            throw new IllegalArgumentException("作者不能为空");
        }
        if (author.length() > 60) {
            throw new IllegalArgumentException("作者不能超过 60 个字符");
        }

        String category = book.getCategory() == null ? "" : book.getCategory().trim();
        if (category.isEmpty()) {
            category = "其他";
        }
        if (category.length() > 30) {
            throw new IllegalArgumentException("分类不能超过 30 个字符");
        }

        String isbn = book.getIsbn() == null ? "" : book.getIsbn().trim();
        if (isbn.isEmpty()) {
            isbn = null;
        } else {
            isbn = isbn.replaceAll("[\\s-]", "").toUpperCase();
            if (!ISBN_10.matcher(isbn).matches() && !ISBN_13.matcher(isbn).matches()) {
                throw new IllegalArgumentException("ISBN 应为 10 位或 13 位（可含连字符）");
            }
        }

        BigDecimal price = book.getPrice();
        if (price == null) {
            throw new IllegalArgumentException("价格不能为空");
        }
        if (price.signum() < 0) {
            throw new IllegalArgumentException("价格不能为负数");
        }
        if (price.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("价格超出可存储范围");
        }
        if (price.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("价格最多保留两位小数");
        }

        if (book.getStock() < 0) {
            throw new IllegalArgumentException("库存不能为负数");
        }

        book.setTitle(title);
        book.setAuthor(author);
        book.setCategory(category);
        book.setIsbn(isbn);
        book.setPrice(price.setScale(2, RoundingMode.UNNECESSARY));
    }
}
