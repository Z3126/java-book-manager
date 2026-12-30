package com.github.z3126.library.dto;

import com.github.z3126.library.dto.ReaderDtos.ProgressView;

/**
 * 公开电子书目录 DTO：只暴露元数据，不存放或返回版权正文。
 */
public final class EbookDtos {

    private EbookDtos() {
    }

    /**
     * @param progress 当前请求用户对该书的进度；匿名或未开始阅读时为 null
     */
    public record EbookView(String id, String title, String originalTitle, String author, String originalAuthor,
                            int published, String category, String language, String palette, String monogram,
                            int chapters, int epochs, String filename, String file, String sourceUrl, String license,
                            String blurb, ProgressView progress) {
    }
}
