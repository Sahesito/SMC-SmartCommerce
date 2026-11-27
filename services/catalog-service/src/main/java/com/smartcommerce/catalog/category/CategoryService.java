package com.smartcommerce.catalog.category;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class CategoryService {

    private final CategoryRepository categories;

    public CategoryService(CategoryRepository categories) {
        this.categories = categories;
    }

    @Transactional(readOnly = true)
    public List<Category> list(Caller caller, UUID companyId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        return categories.findByCompanyId(companyId);
    }

    @Transactional
    public Category create(Caller caller, UUID companyId, CategoryRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        requireParentOfCompany(request.parentId(), companyId);
        Category category = new Category(companyId, request.name().trim(), request.parentId());
        return categories.save(category);
    }

    @Transactional
    public Category update(Caller caller, UUID companyId, UUID id, CategoryRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        Category category = categories.findByIdAndCompanyId(id, companyId)
                .orElseThrow(ApiException::notFound);
        requireParentOfCompany(request.parentId(), companyId);
        category.setName(request.name().trim());
        category.setParentId(request.parentId());
        if (request.status() != null) category.setStatus(request.status());
        return category;
    }

    private void requireParentOfCompany(UUID parentId, UUID companyId) {
        if (parentId != null && !categories.existsByIdAndCompanyId(parentId, companyId)) {
            throw ApiException.notFound();
        }
    }
}