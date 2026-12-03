package com.smartcommerce.inventory.stock;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record IssueLine(
        @NotNull UUID productId,
        @NotNull @Digits(integer = 11, fraction = 3) BigDecimal quantity) {
}