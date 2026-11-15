package com.smartcommerce.identity.security;

import java.util.Set;
import java.util.UUID;

/** Quién hace la petición, tal como lo dice el token. tenantId es null para el administrador de plataforma. */
public record Caller(UUID userId, UUID tenantId, boolean platformAdmin, Set<String> roles) {

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}