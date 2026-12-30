package com.github.z3126.library.dto;

import com.fasterxml.jackson.annotation.JsonSetter;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 阅读进度与笔记 DTO。
 */
public final class ReaderDtos {

    private ReaderDtos() {
    }

    public record ProgressRequest(String location, BigDecimal percentage) {
    }

    public record ProgressView(String ebookId, String location, BigDecimal percentage, long updatedAt) {
    }

    public record NoteCreateRequest(String ebookId, String excerpt, String comment, String location,
                                    BigDecimal percentage) {
    }

    public record NoteView(long id, String ebookId, String excerpt, String comment, String location,
                           BigDecimal percentage, long createdAt) {
    }

    /** 部分更新请求：区分“未提供”与“显式 null”。 */
    public static final class NoteUpdateRequest {

        private final Map<String, Object> values = new LinkedHashMap<>();

        @JsonSetter("excerpt")
        public void excerpt(String value) {
            values.put("excerpt", value);
        }

        @JsonSetter("comment")
        public void comment(String value) {
            values.put("comment", value);
        }

        @JsonSetter("location")
        public void location(String value) {
            values.put("location", value);
        }

        @JsonSetter("percentage")
        public void percentage(BigDecimal value) {
            values.put("percentage", value);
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
    }
}
