package com.smartcommerce.identity.access;

import com.smartcommerce.identity.common.ActiveStatus;

import java.util.UUID;

public record MemberResponse(UUID membershipId, UUID userId, String email, String fullName,
                             String roleCode, UUID branchId, ActiveStatus status) {
}