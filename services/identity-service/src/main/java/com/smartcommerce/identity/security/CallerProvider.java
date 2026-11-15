package com.smartcommerce.identity.security;

import com.smartcommerce.identity.common.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class CallerProvider {

    public Caller current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            throw ApiException.unauthorized();
        }
        Jwt jwt = token.getToken();
        String tenant = jwt.getClaimAsString("tenant_id");
        List<String> roles = jwt.getClaimAsStringList("roles");
        return new Caller(
                UUID.fromString(jwt.getSubject()),
                tenant == null ? null : UUID.fromString(tenant),
                Boolean.TRUE.equals(jwt.getClaimAsBoolean("platform_admin")),
                roles == null ? Set.of() : Set.copyOf(roles));
    }
}