package com.smartcommerce.identity.access;

import com.smartcommerce.identity.common.ActiveStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Reemplazo completo: branchId nulo significa "todas las sucursales de la empresa". */
public record UpdateMembershipRequest(
        @NotBlank @Size(max = 50) String roleCode,
        UUID branchId,
        @NotNull ActiveStatus status) {
}