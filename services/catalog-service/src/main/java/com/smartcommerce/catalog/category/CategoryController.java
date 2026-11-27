package com.smartcommerce.catalog.category;

import com.smartcommerce.platform.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}/categories")
public class CategoryController {

    private final CategoryService service;
    private final CallerProvider callers;

    public CategoryController(CategoryService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    @GetMapping
    public List<CategoryResponse> list(@PathVariable UUID companyId) {
        return service.list(callers.current(), companyId).stream().map(CategoryResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryResponse create(@PathVariable UUID companyId, @Valid @RequestBody CategoryRequest request) {
        return CategoryResponse.from(service.create(callers.current(), companyId, request));
    }

    @PutMapping("/{id}")
    public CategoryResponse update(@PathVariable UUID companyId, @PathVariable UUID id,
                                   @Valid @RequestBody CategoryRequest request) {
        return CategoryResponse.from(service.update(callers.current(), companyId, id, request));
    }
}