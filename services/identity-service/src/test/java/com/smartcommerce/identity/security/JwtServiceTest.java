package com.smartcommerce.identity.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String ISSUER = "https://identity.smartcommerce.local";

    private JwtService service;
    private JwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        KeyPair pair = RsaKeys.generate();
        RSAKey rsaKey = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey(pair.getPrivate())
                .keyIDFromThumbprint()
                .build();
        JwtProperties props = new JwtProperties(ISSUER, Duration.ofMinutes(15), Duration.ofDays(7), null, null);
        service = new JwtService(
                new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey))),
                rsaKey, props, Clock.systemUTC());
        decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) pair.getPublic()).build();
    }

    @Test
    void emiteTokenFirmadoConLosClaimsEsperados() {
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();

        JwtService.IssuedToken issued = service.issueAccessToken(
                userId, "ana@empresa.com", false, companyId, List.of("STORE_MANAGER"));
        Jwt jwt = decoder.decode(issued.value());

        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(ISSUER);
        assertThat(jwt.getClaimAsString("email")).isEqualTo("ana@empresa.com");
        assertThat(jwt.getClaimAsString("tenant_id")).isEqualTo(companyId.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("STORE_MANAGER");
        assertThat(jwt.getClaimAsBoolean("platform_admin")).isFalse();
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plus(Duration.ofMinutes(15)));
    }

    @Test
    void sinEmpresaNoIncluyeTenantId() {
        JwtService.IssuedToken issued = service.issueAccessToken(
                UUID.randomUUID(), "admin@plataforma.com", true, null, List.of());
        Jwt jwt = decoder.decode(issued.value());

        assertThat(jwt.getClaims()).doesNotContainKey("tenant_id");
        assertThat(jwt.getClaimAsBoolean("platform_admin")).isTrue();
    }

    @Test
    void rechazaUnTokenValidadoConOtraClave() {
        JwtService.IssuedToken issued = service.issueAccessToken(
                UUID.randomUUID(), "ana@empresa.com", false, UUID.randomUUID(), List.of("CASHIER"));
        RSAPublicKey otraClave = (RSAPublicKey) RsaKeys.generate().getPublic();
        JwtDecoder otroDecoder = NimbusJwtDecoder.withPublicKey(otraClave).build();

        assertThatThrownBy(() -> otroDecoder.decode(issued.value())).isInstanceOf(JwtException.class);
    }
}