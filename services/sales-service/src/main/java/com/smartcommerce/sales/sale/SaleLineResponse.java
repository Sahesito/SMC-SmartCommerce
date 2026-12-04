package com.smartcommerce.sales.sale;

import java.math.BigDecimal;
import java.util.UUID;

public record SaleLineResponse(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
}