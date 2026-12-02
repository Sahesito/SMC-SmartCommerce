package com.smartcommerce.inventory.reference;

import com.smartcommerce.platform.security.ApiException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestReferenceCheckerTest {

    private final UUID company = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Map<String, Integer> statusByPath = new ConcurrentHashMap<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServerAndAuthenticate() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            int status = statusByPath.getOrDefault(exchange.getRequestURI().getPath(), 404);
            byte[] body = (status == 200 ? "{\"status\":\"ACTIVE\"}" : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();

        Jwt jwt = Jwt.withTokenValue("token-de-prueba").header("alg", "none").subject("usuario").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void cleanUp() {
        server.stop(0);
        SecurityContextHolder.clearContext();
    }

    private RestReferenceChecker checker() {
        return new RestReferenceChecker(baseUrl, baseUrl);
    }

    private String productPath() {
        return "/api/companies/" + company + "/products/" + product;
    }

    private String branchPath() {
        return "/api/companies/" + company + "/branches/" + branch;
    }

    private static void assertStatus(Throwable error, HttpStatus expected) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }

    @Test
    void devuelveElEstadoDelProductoYReenviaElTokenDeQuienLlama() {
        statusByPath.put(productPath(), 200);

        assertThat(checker().productStatus(company, product)).isEqualTo("ACTIVE");
        assertThat(lastAuthorization.get()).isEqualTo("Bearer token-de-prueba");
    }

    @Test
    void unProductoQueElCatalogoNoConoceDa404() {
        assertThatThrownBy(() -> checker().productStatus(company, product))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
    }

    @Test
    void unErrorDelCatalogoDa503() {
        statusByPath.put(productPath(), 500);

        assertThatThrownBy(() -> checker().productStatus(company, product))
                .satisfies(ex -> assertStatus(ex, HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void siElCatalogoNoResponde503() {
        server.stop(0);

        assertThatThrownBy(() -> checker().productStatus(company, product))
                .satisfies(ex -> assertStatus(ex, HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void unaSucursalDeLaEmpresaPasaLaComprobacion() {
        statusByPath.put(branchPath(), 200);

        assertThatCode(() -> checker().requireBranch(company, branch)).doesNotThrowAnyException();
        assertThat(lastAuthorization.get()).isEqualTo("Bearer token-de-prueba");
    }

    @Test
    void unaSucursalQueNoEsDeLaEmpresaDa404() {
        assertThatThrownBy(() -> checker().requireBranch(company, branch))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
    }

    @Test
    void sinUsuarioAutenticadoDa401() {
        SecurityContextHolder.clearContext();
        statusByPath.put(productPath(), 200);

        assertThatThrownBy(() -> checker().productStatus(company, product))
                .satisfies(ex -> assertStatus(ex, HttpStatus.UNAUTHORIZED));
    }
}