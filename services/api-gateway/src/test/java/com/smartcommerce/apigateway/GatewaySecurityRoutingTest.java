package com.smartcommerce.apigateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.cloud.service-registry.auto-registration.enabled=false"
})
class GatewaySecurityRoutingTest {

    private static final String ISSUER = "https://identity.smartcommerce.local";
    private static final RSAKey SIGNING_KEY = newKey();
    private static final RSAKey ATTACKER_KEY = newKey(); // mismo kid, otro material criptográfico
    private static final AtomicInteger DOWNSTREAM_CALLS = new AtomicInteger();
    private static final AtomicReference<String> LAST_AUTHORIZATION = new AtomicReference<>();
    private static final HttpServer DOWNSTREAM = startDownstream();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + DOWNSTREAM.getAddress().getPort();
        registry.add("IDENTITY_SERVICE_URI", () -> base);
        registry.add("smartcommerce.jwt.jwk-set-uri", () -> base + "/.well-known/jwks.json");
    }

    @Value("${local.server.port}")
    private int port;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        DOWNSTREAM_CALLS.set(0);
        LAST_AUTHORIZATION.set(null);
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @Test
    void lasRutasPublicasDeAutenticacionPasanSinToken() {
        for (String path : List.of("/api/auth/login", "/api/auth/refresh", "/api/auth/logout")) {
            client.post().uri(path).contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                    .exchange().expectStatus().isOk();
        }
        assertThat(DOWNSTREAM_CALLS.get()).isEqualTo(3);
    }

    @Test
    void sinTokenLasRutasProtegidasDan401YNoLlegaAlServicio() {
        client.get().uri("/api/companies").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/auth/me").exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/auth/change-password").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isUnauthorized();
        // Solo POST es público en el login:
        client.get().uri("/api/auth/login").exchange().expectStatus().isUnauthorized();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    @Test
    void unTokenValidoSeEnrutaYElGatewayReenviaLaCabeceraAuthorization() {
        String token = validToken();

        client.get().uri("/api/companies").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange().expectStatus().isOk();

        assertThat(DOWNSTREAM_CALLS.get()).isEqualTo(1);
        assertThat(LAST_AUTHORIZATION.get()).isEqualTo("Bearer " + token);
    }

    @Test
    void unTokenFirmadoConOtraClaveDa401() {
        String forged = token(ATTACKER_KEY, ISSUER, Instant.now(), Instant.now().plus(Duration.ofMinutes(15)));

        client.get().uri("/api/companies").header(HttpHeaders.AUTHORIZATION, "Bearer " + forged)
                .exchange().expectStatus().isUnauthorized();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    @Test
    void unTokenDeOtroEmisorDa401() {
        String token = token(SIGNING_KEY, "https://emisor-falso.example", Instant.now(),
                Instant.now().plus(Duration.ofMinutes(15)));

        client.get().uri("/api/companies").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange().expectStatus().isUnauthorized();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    @Test
    void unTokenVencidoDa401() {
        Instant now = Instant.now();
        String expired = token(SIGNING_KEY, ISSUER, now.minus(Duration.ofHours(2)), now.minus(Duration.ofHours(1)));

        client.get().uri("/api/companies").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange().expectStatus().isUnauthorized();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    @Test
    void unTokenConElContenidoManipuladoDa401() {
        String[] parts = validToken().split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("usuario-prueba", "otro-usuario");
        String tampered = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];
        assertThat(payload).contains("otro-usuario");

        client.get().uri("/api/companies").header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered)
                .exchange().expectStatus().isUnauthorized();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    @Test
    void unaRutaInexistenteConTokenValidoDa404SinLlegarAlServicio() {
        client.get().uri("/api/otra-cosa").header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken())
                .exchange().expectStatus().isNotFound();

        assertThat(DOWNSTREAM_CALLS.get()).isZero();
    }

    // ---- ayudantes ----

    private static String validToken() {
        Instant now = Instant.now();
        return token(SIGNING_KEY, ISSUER, now, now.plus(Duration.ofMinutes(15)));
    }

    private static String token(RSAKey key, String issuer, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject("usuario-prueba")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)))
                .encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Servicio falso: publica la clave pública y responde 200 en /api, contando las llamadas. */
    private static HttpServer startDownstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            String jwks = new JWKSet(SIGNING_KEY.toPublicJWK()).toString();
            server.createContext("/.well-known/jwks.json", exchange -> respond(exchange, jwks));
            server.createContext("/api", exchange -> {
                DOWNSTREAM_CALLS.incrementAndGet();
                LAST_AUTHORIZATION.set(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                respond(exchange, "{\"ok\":true}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}