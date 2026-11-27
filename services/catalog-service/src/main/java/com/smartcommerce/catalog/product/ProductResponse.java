package com.smartcommerce.catalog.product;

import java.time.Instant;
import java.util.UUID;

public record ProductResponse(UUID id, UUID companyId, String sku, String name, String description,
                              UUID categoryId, String unit, String barcode, String status, Instant createdAt) {
    public static ProductResponse from(Product p) {
        return new ProductResponse(p.getId(), p.getCompanyId(), p.getSku(), p.getName(), p.getDescription(),
                p.getCategoryId(), p.getUnit(), p.getBarcode(), p.getStatus(), p.getCreatedAt());
    }
}