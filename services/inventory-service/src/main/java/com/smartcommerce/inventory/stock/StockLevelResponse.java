package com.smartcommerce.inventory.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StockLevelResponse(UUID productId, BigDecimal quantity, Instant updatedAt) {

    public static StockLevelResponse from(StockRepository.StockRow row) {
        return new StockLevelResponse(row.productId(), row.quantity(), row.updatedAt().toInstant());
    }
}