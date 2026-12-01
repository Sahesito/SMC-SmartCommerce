package com.smartcommerce.inventory.stock;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * RECEIPT y ISSUE llevan una cantidad positiva (el signo lo pone el tipo).
 * ADJUSTMENT lleva la cantidad con signo y no puede ser cero.
 */
public record MovementRequest(
        @NotNull UUID branchId,
        @NotNull UUID productId,
        @NotNull MovementType type,
        @NotNull @Digits(integer = 11, fraction = 3) BigDecimal quantity,
        @Size(max = 255) String reason) {
}