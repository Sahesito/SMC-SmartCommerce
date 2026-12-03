package com.smartcommerce.inventory.stock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record IssueRequest(
        @NotNull UUID branchId,
        @Size(max = 255) String reason,
        @NotEmpty @Size(max = 100) List<@Valid IssueLine> lines) {
}