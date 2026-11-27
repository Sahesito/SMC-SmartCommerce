package com.smartcommerce.catalog.category;

import java.time.Instant;
import java.util.UUID;

public record CategoryResponse(UUID id, UUID companyId, String name, UUID parentId, String status, Instant createdAt) {
    public static CategoryResponse from(Category c) {
        return new CategoryResponse(c.getId(), c.getCompanyId(), c.getName(), c.getParentId(), c.getStatus(), c.getCreatedAt());
    }
}