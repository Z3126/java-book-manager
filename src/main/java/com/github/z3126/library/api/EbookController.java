package com.github.z3126.library.api;

import com.github.z3126.library.dto.EbookDtos.EbookView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.EbookCatalog;
import com.github.z3126.library.service.ReaderService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 公开电子书目录：无需登录即可读取元数据；携带有效 Bearer 令牌时附带该用户自己的阅读进度。
 */
@RestController
@RequestMapping("/api/ebooks")
public class EbookController {

    private final EbookCatalog ebookCatalog;
    private final ReaderService readerService;

    public EbookController(EbookCatalog ebookCatalog, ReaderService readerService) {
        this.ebookCatalog = ebookCatalog;
        this.readerService = readerService;
    }

    @GetMapping
    public List<EbookView> list(@AuthenticationPrincipal AuthUser user) {
        List<EbookView> result = new ArrayList<>();
        for (EbookView ebook : ebookCatalog.list()) {
            EbookView withProgress = new EbookView(
                    ebook.id(), ebook.title(), ebook.originalTitle(), ebook.author(), ebook.originalAuthor(),
                    ebook.published(), ebook.category(), ebook.language(), ebook.palette(), ebook.monogram(),
                    ebook.chapters(), ebook.epochs(), ebook.filename(), ebook.file(), ebook.sourceUrl(),
                    ebook.license(), ebook.blurb(),
                    user == null ? null : readerService.findProgress(user.id(), ebook.id()));
            result.add(withProgress);
        }
        return result;
    }
}
