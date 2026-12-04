package com.smartcommerce.sales.price;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PriceResponse(UUID productId, BigDecimal unitPrice, Instant updatedAt) {

    public static PriceResponse from(PriceRepository.PriceRow row) {
        return new PriceResponse(row.productId(), row.unitPrice(), row.updatedAt().toInstant());
    }
}