package com.github.z3126.library.api;

import com.github.z3126.library.dto.EbookDtos.EbookView;
import com.github.z3126.library.dto.ReaderDtos.ProgressView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.EbookCatalog;
import com.github.z3126.library.service.ReaderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 电子书目录合并进度时只允许一次批量查询，不能按每本书逐条查库。
 */
@ExtendWith(MockitoExtension.class)
class EbookControllerBatchProgressTest {

    @Mock
    private EbookCatalog ebookCatalog;

    @Mock
    private ReaderService readerService;

    private EbookView ebook(String id) {
        return new EbookView(id, "标题-" + id, "Original", "作者", "Author", 1900, "文学", "English",
                "forest", "书", 1, 1, id + ".epub", "assets/ebooks/" + id + ".epub",
                "https://www.gutenberg.org/", "Public domain", "简介", null);
    }

    @Test
    void loadsUserProgressOnceForAllEbooks() {
        when(ebookCatalog.list()).thenReturn(List.of(ebook("alice"), ebook("pride-prejudice"), ebook("sherlock-holmes")));
        ProgressView progress = new ProgressView("alice", "cfi", new BigDecimal("12.50"), 123L);
        when(readerService.listProgress(7L)).thenReturn(List.of(progress));

        List<EbookView> result = new EbookController(ebookCatalog, readerService)
                .list(new AuthUser(7L, "reader", "读者", "reader"));

        assertThat(result).hasSize(3);
        assertThat(result.get(0).progress()).isEqualTo(progress);
        assertThat(result.get(1).progress()).isNull();
        assertThat(result.get(2).progress()).isNull();
        verify(readerService, times(1)).listProgress(7L);
        verify(readerService, never()).findProgress(anyLong(), anyString());
    }
}
