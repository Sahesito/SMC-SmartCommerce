package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}/branches")
public class BranchController {

    private final BranchService service;
    private final CallerProvider callers;

    public BranchController(BranchService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    @GetMapping
    public List<BranchResponse> list(@PathVariable UUID companyId) {
        return service.list(callers.current(), companyId).stream().map(BranchResponse::from).toList();
    }

    @GetMapping("/{branchId}")
    public BranchResponse get(@PathVariable UUID companyId, @PathVariable UUID branchId) {
        return BranchResponse.from(service.get(callers.current(), companyId, branchId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BranchResponse create(@PathVariable UUID companyId, @Valid @RequestBody BranchRequest request) {
        return BranchResponse.from(service.create(callers.current(), companyId, request));
    }

    @PutMapping("/{branchId}")
    public BranchResponse update(@PathVariable UUID companyId, @PathVariable UUID branchId,
                                 @Valid @RequestBody BranchRequest request) {
        return BranchResponse.from(service.update(callers.current(), companyId, branchId, request));
    }
}