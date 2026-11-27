package com.smartcommerce.catalog.product;

import com.smartcommerce.platform.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}/products")
public class ProductController {

    private final ProductService service;
    private final CallerProvider callers;

    public ProductController(ProductService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    @GetMapping
    public Page<ProductResponse> list(@PathVariable UUID companyId,
                                      @PageableDefault(size = 20) Pageable pageable) {
        return service.list(callers.current(), companyId, pageable).map(ProductResponse::from);
    }

    @GetMapping("/{id}")
    public ProductResponse get(@PathVariable UUID companyId, @PathVariable UUID id) {
        return ProductResponse.from(service.get(callers.current(), companyId, id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse create(@PathVariable UUID companyId, @Valid @RequestBody ProductRequest request) {
        return ProductResponse.from(service.create(callers.current(), companyId, request));
    }

    @PutMapping("/{id}")
    public ProductResponse update(@PathVariable UUID companyId, @PathVariable UUID id,
                                  @Valid @RequestBody ProductRequest request) {
        return ProductResponse.from(service.update(callers.current(), companyId, id, request));
    }
}