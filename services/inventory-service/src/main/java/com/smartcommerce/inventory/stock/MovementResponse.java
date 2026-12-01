package com.smartcommerce.inventory.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MovementResponse(UUID id, UUID companyId, UUID branchId, UUID productId, MovementType type,
                               BigDecimal quantityDelta, BigDecimal resultingQuantity, String reason,
                               String idempotencyKey, UUID createdBy, Instant createdAt) {

    public static MovementResponse from(StockRepository.MovementRow row) {
        return new MovementResponse(row.id(), row.companyId(), row.branchId(), row.productId(),
                MovementType.valueOf(row.type()), row.quantityDelta(), row.resultingQuantity(), row.reason(),
                row.idempotencyKey(), row.createdBy(), row.createdAt().toInstant());
    }
}