package com.smartcommerce.catalog.product;

import com.smartcommerce.catalog.category.CategoryRepository;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class ProductService {

    private final ProductRepository products;
    private final CategoryRepository categories;

    public ProductService(ProductRepository products, CategoryRepository categories) {
        this.products = products;
        this.categories = categories;
    }

    @Transactional(readOnly = true)
    public Page<Product> list(Caller caller, UUID companyId, Pageable pageable) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        return products.findByCompanyId(companyId, pageable);
    }

    @Transactional(readOnly = true)
    public Product get(Caller caller, UUID companyId, UUID id) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        return products.findByIdAndCompanyId(id, companyId).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Product create(Caller caller, UUID companyId, ProductRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        String sku = request.sku().trim().toUpperCase(Locale.ROOT);
        if (products.existsByCompanyIdAndSku(companyId, sku)) {
            throw ApiException.conflict("El SKU ya existe en esta empresa");
        }
        requireCategoryOfCompany(request.categoryId(), companyId);
        Product product = new Product(companyId, sku, request.name().trim(), request.unit().trim().toUpperCase(Locale.ROOT));
        product.setDescription(request.description());
        product.setCategoryId(request.categoryId());
        product.setBarcode(request.barcode());
        return products.save(product);
    }

    @Transactional
    public Product update(Caller caller, UUID companyId, UUID id, ProductRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        Product product = products.findByIdAndCompanyId(id, companyId).orElseThrow(ApiException::notFound);
        requireCategoryOfCompany(request.categoryId(), companyId);
        product.setName(request.name().trim());
        product.setDescription(request.description());
        product.setCategoryId(request.categoryId());
        product.setUnit(request.unit().trim().toUpperCase(Locale.ROOT));
        product.setBarcode(request.barcode());
        if (request.status() != null) product.setStatus(request.status());
        return product;
    }

    private void requireCategoryOfCompany(UUID categoryId, UUID companyId) {
        if (categoryId != null && !categories.existsByIdAndCompanyId(categoryId, companyId)) {
            throw ApiException.notFound();
        }
    }
}