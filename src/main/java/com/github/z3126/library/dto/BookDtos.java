package com.github.z3126.library.dto;

import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 个人书架 DTO：字段名与前端契约保持一致。
 */
public final class BookDtos {

    private BookDtos() {
    }

    /** 返回给前端的个人图书，addedAt 为毫秒时间戳；version 为乐观锁版本（初始 0，每次更新 +1）。 */
    public record BookView(String id, String title, String author, String category, String status,
                           Integer rating, String palette, String note, long addedAt, int version) {
    }

    public record BookCreateRequest(String title, String author, String category, String status,
                                    Integer rating, String palette, String note) {
    }

    /**
     * 分页响应信封（仅当请求带 page 或 size 参数时返回）：
     * page 从 1 开始；size 为请求的每页数量（缺省 20，最大 100）；total 为满足筛选条件的总条数；
     * totalPages = ceil(total / size)，total 为 0 时为 0。
     */
    public record BookPage(List<BookView> items, int page, int size, long total, int totalPages) {
    }

    /**
     * 部分更新请求：只记录请求体中实际出现的字段，以区分“未提供”与“显式 null”。
     */
    public static final class BookUpdateRequest {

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

        @JsonSetter("status")
        public void status(String value) {
            values.put("status", value);
        }

        @JsonSetter("rating")
        public void rating(Integer value) {
            values.put("rating", value);
        }

        @JsonSetter("palette")
        public void palette(String value) {
            values.put("palette", value);
        }

        @JsonSetter("note")
        public void note(String value) {
            values.put("note", value);
        }

        public boolean has(String field) {
            return values.containsKey(field);
        }

        public String text(String field) {
            return (String) values.get(field);
        }

        public Integer rating() {
            return (Integer) values.get("rating");
        }
    }
}
