package com.smartcommerce.inventory;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tokens firmados con una clave de prueba y un servidor JWKS falso, como el de identity-service. */
final class TestJwt {

    static final String ISSUER = "https://identity.smartcommerce.local";
    private static final String KEY_ID = "test-key";

    private static final RSAKey SIGNING_KEY = newKey();
    private static final RSAKey ATTACKER_KEY = newKey(); // mismo kid, otro material criptográfico
    private static final HttpServer JWKS_SERVER = startJwksServer();

    private TestJwt() {
    }

    static String jwksUri() {
        return "http://localhost:" + JWKS_SERVER.getAddress().getPort() + "/.well-known/jwks.json";
    }

    static String platformAdminToken() {
        return token(SIGNING_KEY, null, true, List.of());
    }

    static String warehouseKeeperToken(UUID companyId) {
        return token(SIGNING_KEY, companyId, false, List.of("WAREHOUSE_KEEPER"));
    }

    static String cashierToken(UUID companyId) {
        return token(SIGNING_KEY, companyId, false, List.of("CASHIER"));
    }

    /** Token de encargado de almacén firmado con otra clave: debe ser rechazado. */
    static String forgedToken(UUID companyId) {
        return token(ATTACKER_KEY, companyId, false, List.of("WAREHOUSE_KEEPER"));
    }

    private static String token(RSAKey key, UUID tenantId, boolean platformAdmin, List<String> roles) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .claim("platform_admin", platformAdmin)
                .claim("roles", roles);
        if (tenantId != null) {
            claims.claim("tenant_id", tenantId.toString());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)))
                .encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startJwksServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            byte[] body = new JWKSet(SIGNING_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String storeManagerToken(UUID companyId) {
        return token(SIGNING_KEY, companyId, false, List.of("STORE_MANAGER"));
    }

    static String auditorToken(UUID companyId) {
        return token(SIGNING_KEY, companyId, false, List.of("AUDITOR"));
    }
}