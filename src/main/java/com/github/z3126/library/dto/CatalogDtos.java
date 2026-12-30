package com.github.z3126.library.dto;

import com.fasterxml.jackson.annotation.JsonSetter;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 图书馆藏 DTO：独立于个人书架，字段与原控制台项目一致。
 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record CatalogBookView(long id, String title, String author, String category,
                                  String isbn, BigDecimal price, int stock) {
    }

    public record CatalogBookCreateRequest(String title, String author, String category,
                                           String isbn, BigDecimal price, Integer stock) {
    }

    /** 部分更新请求：区分“未提供”与“显式 null”。 */
    public static final class CatalogBookUpdateRequest {

        private final Map<String, Object> values = new LinkedHashMap<>();

        @JsonSetter("title")
        public void title(String value) {
            values.put("title", value);
        }

        @JsonSetter("author")
        public void author(String value) {
            values.put("author", value);
        }

        @JsonSetter("category")
        public void category(String value) {
            values.put("category", value);
        }

        @JsonSetter("isbn")
        public void isbn(String value) {
            values.put("isbn", value);
        }

        @JsonSetter("price")
        public void price(BigDecimal value) {
            values.put("price", value);
        }

        @JsonSetter("stock")
        public void stock(Integer value) {
            values.put("stock", value);
        }

        public boolean has(String field) {
            return values.containsKey(field);
        }

        public String text(String field) {
            return (String) values.get(field);
        }

        public BigDecimal decimal(String field) {
            return (BigDecimal) values.get(field);
        }

        public Integer integer(String field) {
            return (Integer) values.get(field);
        }
    }
}
