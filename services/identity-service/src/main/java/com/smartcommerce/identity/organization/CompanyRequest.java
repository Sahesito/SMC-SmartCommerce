package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ActiveStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CompanyRequest(
        @NotBlank @Size(max = 150) String name,
        @Size(max = 20) String taxId,
        ActiveStatus status) {
}