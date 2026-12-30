package com.github.z3126.library.api;

import com.github.z3126.library.dto.BookDtos.BookCreateRequest;
import com.github.z3126.library.dto.BookDtos.BookUpdateRequest;
import com.github.z3126.library.dto.BookDtos.BookView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.ShelfService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    @GetMapping
    public List<BookView> list(@AuthenticationPrincipal AuthUser user,
                               @RequestParam(required = false) String query,
                               @RequestParam(required = false) String status,
                               @RequestParam(required = false) String sort) {
        return shelfService.list(user.id(), query, status, sort);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BookView create(@AuthenticationPrincipal AuthUser user, @RequestBody BookCreateRequest request) {
        return shelfService.create(user.id(), request);
    }

    @PutMapping("/{id}")
    public BookView update(@AuthenticationPrincipal AuthUser user, @PathVariable String id,
                           @RequestBody BookUpdateRequest request) {
        return shelfService.update(user.id(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthUser user, @PathVariable String id) {
        shelfService.delete(user.id(), id);
    }
}
