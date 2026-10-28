package com.smartcommerce.identity.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.io.Resource;

import java.time.Duration;

@ConfigurationProperties(prefix = "smartcommerce.jwt")
public record JwtProperties(
        @DefaultValue("https://identity.smartcommerce.local") String issuer,
        @DefaultValue("15m") Duration accessTokenTtl,
        @DefaultValue("7d") Duration refreshTokenTtl,
        Resource privateKey,
        Resource publicKey) {
}