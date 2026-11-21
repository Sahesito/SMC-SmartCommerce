package com.smartcommerce.platform.security;

import java.util.Set;
import java.util.UUID;

public record Caller(UUID userId, UUID tenantId, boolean platformAdmin, Set<String> roles) {

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}