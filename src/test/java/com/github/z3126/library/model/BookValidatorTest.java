package com.github.z3126.library.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class BookValidatorTest {

    private static Book validBook() {
        return new Book(" Java 编程思想 ", " Bruce Eckel ", "  ", " 978-7-111-21382-6 ",
                new BigDecimal("108.00"), 3);
    }

    @Test
    void normalizesWhitespaceIsbnAndDefaultCategory() {
        Book book = validBook();

        BookValidator.normalizeAndValidate(book);

        assertEquals("Java 编程思想", book.getTitle());
        assertEquals("Bruce Eckel", book.getAuthor());
        assertEquals("其他", book.getCategory());
        assertEquals("9787111213826", book.getIsbn());
        assertEquals(new BigDecimal("108.00"), book.getPrice());
        assertEquals(3, book.getStock());
    }

    @Test
    void acceptsIsbn10WithXCheckDigitAndLowerCaseX() {
        Book book = validBook();
        book.setIsbn("0-8044-2957-x");

        BookValidator.normalizeAndValidate(book);

        assertEquals("080442957X", book.getIsbn());
    }

    @Test
    void treatsBlankIsbnAsNullSoMultipleBooksMayOmitIt() {
        Book book = validBook();
        book.setIsbn("   ");

        BookValidator.normalizeAndValidate(book);

        assertNull(book.getIsbn());
    }

    @Test
    void rejectsBlankTitle() {
        Book book = validBook();
        book.setTitle("   ");

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("书名不能为空", error.getMessage());
    }

    @Test
    void rejectsBlankAuthor() {
        Book book = validBook();
        book.setAuthor(null);

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("作者不能为空", error.getMessage());
    }

    @Test
    void rejectsMalformedIsbn() {
        Book book = validBook();
        book.setIsbn("12345");

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("ISBN 应为 10 位或 13 位（可含连字符）", error.getMessage());
    }

    @Test
    void rejectsNegativePrice() {
        Book book = validBook();
        book.setPrice(new BigDecimal("-0.01"));

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("价格不能为负数", error.getMessage());
    }

    @Test
    void rejectsMoreThanTwoDecimalPlacesForPrice() {
        Book book = validBook();
        book.setPrice(new BigDecimal("12.345"));

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("价格最多保留两位小数", error.getMessage());
    }

    @Test
    void rejectsNegativeStock() {
        Book book = validBook();
        book.setStock(-1);

        IllegalArgumentException error =
                assertThrows(IllegalArgumentException.class, () -> BookValidator.normalizeAndValidate(book));
        assertEquals("库存不能为负数", error.getMessage());
    }
}
