package com.github.z3126.library.api;

import com.github.z3126.library.dto.ReaderDtos.NoteCreateRequest;
import com.github.z3126.library.dto.ReaderDtos.NoteUpdateRequest;
import com.github.z3126.library.dto.ReaderDtos.NoteView;
import com.github.z3126.library.dto.ReaderDtos.ProgressRequest;
import com.github.z3126.library.dto.ReaderDtos.ProgressView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.ReaderService;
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
 * 阅读同步端点：阅读进度与读书笔记（都需要登录，数据按当前用户隔离）。
 */
@RestController
@RequestMapping("/api/reader")
public class ReaderController {

    private final ReaderService readerService;

    public ReaderController(ReaderService readerService) {
        this.readerService = readerService;
    }

    @GetMapping("/progress")
    public List<ProgressView> listProgress(@AuthenticationPrincipal AuthUser user) {
        return readerService.listProgress(user.id());
    }

    @PutMapping("/progress/{ebookId}")
    public ProgressView upsertProgress(@AuthenticationPrincipal AuthUser user, @PathVariable String ebookId,
                                       @RequestBody ProgressRequest request) {
        return readerService.upsertProgress(user.id(), ebookId, request);
    }

    @GetMapping("/notes")
    public List<NoteView> listNotes(@AuthenticationPrincipal AuthUser user,
                                    @RequestParam(required = false) String ebookId) {
        return readerService.listNotes(user.id(), ebookId);
    }

    @PostMapping("/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public NoteView createNote(@AuthenticationPrincipal AuthUser user, @RequestBody NoteCreateRequest request) {
        return readerService.createNote(user.id(), request);
    }

    @PutMapping("/notes/{id}")
    public NoteView updateNote(@AuthenticationPrincipal AuthUser user, @PathVariable long id,
                               @RequestBody NoteUpdateRequest request) {
        return readerService.updateNote(user.id(), id, request);
    }

    @DeleteMapping("/notes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteNote(@AuthenticationPrincipal AuthUser user, @PathVariable long id) {
        readerService.deleteNote(user.id(), id);
    }
}
