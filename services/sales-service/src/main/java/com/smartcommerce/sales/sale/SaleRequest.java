package com.smartcommerce.sales.sale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record SaleRequest(
        @NotNull UUID branchId,
        @NotEmpty @Size(max = 100) List<@Valid SaleLineRequest> lines) {
}