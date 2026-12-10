package com.smartcommerce.sales.inventory;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.sales.inventory.InventoryClient.InventoryLine;
import com.smartcommerce.sales.inventory.InventoryClient.IssueOutcome;
import com.smartcommerce.sales.inventory.InventoryClient.Result;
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
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestInventoryClientTest {

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final AtomicReference<String> lastMethod = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final AtomicReference<String> lastIdempotencyKey = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    private volatile int responseStatus = 201;
    private volatile String responseBody = "";
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServerAndAuthenticate() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            lastMethod.set(exchange.getRequestMethod());
            lastPath.set(exchange.getRequestURI().getPath());
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastIdempotencyKey.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
            exchange.sendResponseHeaders(responseStatus, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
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

    private IssueOutcome issue() {
        return new RestInventoryClient(baseUrl).issue(company, branch, "sale-1", "venta 1",
                List.of(new InventoryLine(product, new BigDecimal("2"))));
    }

    @Test
    void unaRespuestaExitosaSeInterpretaComoAplicadaYSeEnviaTodoLoNecesario() {
        responseStatus = 201;

        IssueOutcome outcome = issue();

        assertThat(outcome.result()).isEqualTo(Result.APPLIED);
        assertThat(lastMethod.get()).isEqualTo("POST");
        assertThat(lastPath.get()).isEqualTo("/api/companies/" + company + "/inventory/issues");
        assertThat(lastAuthorization.get()).isEqualTo("Bearer token-de-prueba");
        assertThat(lastIdempotencyKey.get()).isEqualTo("sale-1");
        assertThat(lastBody.get())
                .contains("\"branchId\":\"" + branch + "\"")
                .contains("\"productId\":\"" + product + "\"")
                .contains("\"quantity\":2");
    }

    @Test
    void unConflictoSeInterpretaComoRechazoConElMotivoDeInventario() {
        responseStatus = 409;
        responseBody = "{\"status\":409,\"detail\":\"Stock insuficiente para el producto " + product + "\"}";

        IssueOutcome outcome = issue();

        assertThat(outcome.result()).isEqualTo(Result.REJECTED);
        assertThat(outcome.reason()).isEqualTo("Stock insuficiente para el producto " + product);
    }

    @Test
    void unaRespuestaDeClienteSinDetalleSeInterpretaComoRechazoGenerico() {
        responseStatus = 403;
        responseBody = "{}";

        IssueOutcome outcome = issue();

        assertThat(outcome.result()).isEqualTo(Result.REJECTED);
        assertThat(outcome.reason()).isEqualTo("Rechazada por inventario (HTTP 403)");
    }

    @Test
    void unErrorDelServidorSeInterpretaComoNoDisponible() {
        responseStatus = 500;
        responseBody = "{}";

        assertThat(issue().result()).isEqualTo(Result.UNAVAILABLE);
    }

    @Test
    void siInventarioNoResponderSeInterpretaComoNoDisponible() {
        RestInventoryClient client = new RestInventoryClient(baseUrl);
        server.stop(0);

        IssueOutcome outcome = client.issue(company, branch, "sale-1", "venta 1",
                List.of(new InventoryLine(product, BigDecimal.ONE)));

        assertThat(outcome.result()).isEqualTo(Result.UNAVAILABLE);
    }

    @Test
    void unMotivoMuyLargoSeTruncaA255Caracteres() {
        responseStatus = 409;
        responseBody = "{\"detail\":\"" + "x".repeat(400) + "\"}";

        IssueOutcome outcome = issue();

        assertThat(outcome.result()).isEqualTo(Result.REJECTED);
        assertThat(outcome.reason()).hasSize(255);
    }

    @Test
    void sinUsuarioAutenticadoDa401() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(this::issue).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void laDevolucionSeEnviaALaRutaDeDevolucionesConSuClave() {
        responseStatus = 201;

        IssueOutcome outcome = new RestInventoryClient(baseUrl).returnStock(company, branch, "void-1", "anulación",
                List.of(new InventoryLine(product, new BigDecimal("2"))));

        assertThat(outcome.result()).isEqualTo(Result.APPLIED);
        assertThat(lastPath.get()).isEqualTo("/api/companies/" + company + "/inventory/returns");
        assertThat(lastIdempotencyKey.get()).isEqualTo("void-1");
    }
}