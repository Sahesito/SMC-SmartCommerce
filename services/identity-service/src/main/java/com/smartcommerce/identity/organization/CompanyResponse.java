package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ActiveStatus;

import java.time.Instant;
import java.util.UUID;

public record CompanyResponse(UUID id, String name, String taxId, ActiveStatus status, Instant createdAt) {

    public static CompanyResponse from(Company company) {
        return new CompanyResponse(company.getId(), company.getName(), company.getTaxId(),
                company.getStatus(), company.getCreatedAt());
    }
}