package com.smartcommerce.sales.inventory;

import com.smartcommerce.platform.security.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "smartcommerce.remote.mode", havingValue = "rest", matchIfMissing = true)
public class RestInventoryClient implements InventoryClient {

    private final RestClient inventory;

    public RestInventoryClient(@Value("${smartcommerce.services.inventory-url}") String inventoryUrl) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.inventory = RestClient.builder().baseUrl(inventoryUrl).requestFactory(factory).build();
    }

    @Override
    public IssueOutcome issue(UUID companyId, UUID branchId, String batchKey, String reason,
                              List<InventoryLine> lines) {
        return send("/api/companies/{c}/inventory/issues", companyId, branchId, batchKey, reason, lines);
    }

    @Override
    public IssueOutcome returnStock(UUID companyId, UUID branchId, String batchKey, String reason,
                                    List<InventoryLine> lines) {
        return send("/api/companies/{c}/inventory/returns", companyId, branchId, batchKey, reason, lines);
    }

    private IssueOutcome send(String path, UUID companyId, UUID branchId, String batchKey, String reason,
                              List<InventoryLine> lines) {
        List<Map<String, Object>> bodyLines = lines.stream()
                .map(line -> Map.<String, Object>of("productId", line.productId(), "quantity", line.quantity()))
                .toList();
        Map<String, Object> body = Map.of("branchId", branchId, "reason", reason, "lines", bodyLines);
        try {
            inventory.post().uri(path, companyId)
                    .header(HttpHeaders.AUTHORIZATION, currentBearer())
                    .header("Idempotency-Key", batchKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return IssueOutcome.applied();
        } catch (HttpClientErrorException e) {
            return IssueOutcome.rejected(detailOf(e));
        } catch (RestClientException e) {
            // 5xx, conexión rechazada o tiempo agotado: el resultado es incierto.
            return IssueOutcome.unavailable();
        }
    }

    private static String detailOf(HttpClientErrorException e) {
        String detail = null;
        try {
            Map<?, ?> body = e.getResponseBodyAs(Map.class);
            if (body != null && body.get("detail") != null) {
                detail = body.get("detail").toString();
            }
        } catch (RuntimeException ignored) {
            // Cuerpo ilegible: se usa el mensaje genérico.
        }
        if (detail == null || detail.isBlank()) {
            detail = "Rechazada por inventario (HTTP " + e.getStatusCode().value() + ")";
        }
        return detail.length() > 255 ? detail.substring(0, 255) : detail;
    }

    private static String currentBearer() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return "Bearer " + token.getToken().getTokenValue();
        }
        throw ApiException.unauthorized();
    }
}