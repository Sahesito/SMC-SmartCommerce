package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ActiveStatus;

import java.util.UUID;

public record BranchResponse(UUID id, UUID companyId, String code, String name, String address,
                             ActiveStatus status) {

    public static BranchResponse from(Branch branch) {
        return new BranchResponse(branch.getId(), branch.getCompanyId(), branch.getCode(),
                branch.getName(), branch.getAddress(), branch.getStatus());
    }
}