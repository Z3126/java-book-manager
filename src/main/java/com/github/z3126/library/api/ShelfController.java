package com.github.z3126.library.api;

import com.github.z3126.library.dto.BookDtos.BookCreateRequest;
import com.github.z3126.library.dto.BookDtos.BookPage;
import com.github.z3126.library.dto.BookDtos.BookUpdateRequest;
import com.github.z3126.library.dto.BookDtos.BookView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.ShelfService;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人书架端点（需要登录，数据按当前用户隔离）。
 */
@RestController
@RequestMapping("/api/books")
public class ShelfController {

    private final ShelfService shelfService;

    public ShelfController(ShelfService shelfService) {
        this.shelfService = shelfService;
    }

    /**
     * 书架查询（两种响应形态）：
     * - 不带 page 与 size：返回旧的完整数组 BookView[]（兼容既有前端）；
     * - 带 page 或 size 任一参数：返回分页信封 BookPage {items, page, size, total, totalPages}。
     * 排序始终在 SQL 中完成：sort=recent（added_at 倒序，默认）| title（书名拼音升序）| rating（评分降序，未评分最后）。
     * 分页模式下的 q 为前缀搜索（标题/作者/拼音）；旧参数 query（标题/作者/分类/笔记包含匹配）仍可用。
     */
    @GetMapping
    public Object list(@AuthenticationPrincipal AuthUser user,
                       @RequestParam(required = false) Integer page,
                       @RequestParam(required = false) Integer size,
                       @RequestParam(required = false) String query,
                       @RequestParam(required = false) String q,
                       @RequestParam(required = false) String status,
                       @RequestParam(required = false) String sort) {
        if (page == null && size == null) {
            List<BookView> books = shelfService.list(user.id(), query, status, sort);
            return books;
        }
        BookPage result = shelfService.page(user.id(), query, q, status, sort, page, size);
        return result;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BookView create(@AuthenticationPrincipal AuthUser user, @RequestBody BookCreateRequest request) {
        return shelfService.create(user.id(), request);
    }

    @PutMapping("/{id}")
    public ResponseEntity<BookView> update(@AuthenticationPrincipal AuthUser user, @PathVariable String id,
                                           @RequestBody BookUpdateRequest request,
                                           @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        Long expectedVersion = parseIfMatch(ifMatch);
        BookView updated = shelfService.update(user.id(), id, request, expectedVersion);
        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, "\"" + updated.version() + "\"")
                .body(updated);
    }

    private static Long parseIfMatch(String ifMatch) {
        if (ifMatch == null) {
            return null;
        }
        String value = ifMatch.trim();
        if (value.length() < 3 || value.length() > 12 || value.charAt(0) != '"'
                || value.charAt(value.length() - 1) != '"') {
            throw ApiException.badRequest("If-Match 必须为带引号的版本号，例如 \"0\"");
        }
        String digits = value.substring(1, value.length() - 1);
        if (!digits.matches("[0-9]{1,10}")) {
            throw ApiException.badRequest("If-Match 必须为带引号的版本号，例如 \"0\"");
        }
        long parsed;
        try {
            parsed = Long.parseLong(digits);
        } catch (NumberFormatException overflow) {
            throw ApiException.badRequest("If-Match 版本号超出范围");
        }
        if (parsed > Integer.MAX_VALUE) {
            throw ApiException.badRequest("If-Match 版本号超出范围");
        }
        return parsed;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        shelfService.delete(user.id(), id);
    }
}
