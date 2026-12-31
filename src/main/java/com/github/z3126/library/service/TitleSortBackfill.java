package com.github.z3126.library.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 启动时为缺少 title_sort 的历史书架行回填拼音排序键（例如旧库经 V3 迁移后已有数据、或 V3 之后由旧版本代码写入的行）。
 * 幂等：只处理 title_sort IS NULL 的行，正常启动时查询为空、无写入。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TitleSortBackfill implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TitleSortBackfill.class);

    private final JdbcTemplate jdbcTemplate;

    public TitleSortBackfill(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<Row> rows = jdbcTemplate.query(
                "SELECT id, title FROM reader_books WHERE title_sort IS NULL",
                (rs, rowNum) -> new Row(rs.getString("id"), rs.getString("title")));
        if (rows.isEmpty()) {
            return;
        }
        for (Row row : rows) {
            jdbcTemplate.update("UPDATE reader_books SET title_sort = ? WHERE id = ? AND title_sort IS NULL",
                    TitleSort.key(row.title()), row.id());
        }
        log.info("已为 {} 条历史书架记录回填拼音排序键。", rows.size());
    }

    private record Row(String id, String title) {
    }
}
