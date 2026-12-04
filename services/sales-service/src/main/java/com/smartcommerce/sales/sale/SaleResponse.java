package com.smartcommerce.sales.sale;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SaleResponse(UUID id, UUID companyId, UUID branchId, SaleStatus status, BigDecimal total,
                           String rejectionReason, Instant createdAt, List<SaleLineResponse> lines) {
}