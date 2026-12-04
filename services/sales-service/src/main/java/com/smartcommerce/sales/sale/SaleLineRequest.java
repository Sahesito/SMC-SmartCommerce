package com.smartcommerce.sales.sale;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record SaleLineRequest(
        @NotNull UUID productId,
        @NotNull @Digits(integer = 11, fraction = 3) BigDecimal quantity) {
}