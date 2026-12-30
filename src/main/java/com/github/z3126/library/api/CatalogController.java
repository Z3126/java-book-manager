package com.github.z3126.library.api;

import com.github.z3126.library.dto.CatalogDtos.CatalogBookCreateRequest;
import com.github.z3126.library.dto.CatalogDtos.CatalogBookUpdateRequest;
import com.github.z3126.library.dto.CatalogDtos.CatalogBookView;
import com.github.z3126.library.service.CatalogService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 图书馆馆藏端点（需要登录；独立于个人书架）。
 */
@RestController
@RequestMapping("/api/catalog/books")
public class CatalogController {

    private final CatalogService catalogService;

    public CatalogController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public List<CatalogBookView> list() {
        return catalogService.list();
    }

    @GetMapping("/{id}")
    public CatalogBookView get(@PathVariable long id) {
        return catalogService.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogBookView create(@RequestBody CatalogBookCreateRequest request) {
        return catalogService.create(request);
    }

    @PutMapping("/{id}")
    public CatalogBookView update(@PathVariable long id, @RequestBody CatalogBookUpdateRequest request) {
        return catalogService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        catalogService.delete(id);
    }
}
