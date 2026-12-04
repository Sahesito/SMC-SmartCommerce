package com.smartcommerce.sales.reference;

import com.smartcommerce.platform.security.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "smartcommerce.remote.mode", havingValue = "rest", matchIfMissing = true)
public class RestReferenceChecker implements ReferenceChecker {

    private final RestClient catalog;
    private final RestClient identity;

    public RestReferenceChecker(@Value("${smartcommerce.services.catalog-url}") String catalogUrl,
                                @Value("${smartcommerce.services.identity-url}") String identityUrl) {
        this.catalog = client(catalogUrl);
        this.identity = client(identityUrl);
    }

    @Override
    public void requireBranch(UUID companyId, UUID branchId) {
        head(identity, "/api/companies/{c}/branches/{b}", companyId, branchId);
    }

    @Override
    public void requireProduct(UUID companyId, UUID productId) {
        head(catalog, "/api/companies/{c}/products/{p}", companyId, productId);
    }

    private void head(RestClient client, String uri, Object... variables) {
        try {
            client.get().uri(uri, variables)
                    .header(HttpHeaders.AUTHORIZATION, currentBearer())
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            throw ApiException.notFound();
        } catch (RestClientException e) {
            // Falla cerrada: si no se puede comprobar la referencia, no se sigue.
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Servicio de referencia no disponible");
        }
    }

    static String currentBearer() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return "Bearer " + token.getToken().getTokenValue();
        }
        throw ApiException.unauthorized();
    }

    static RestClient client(String baseUrl) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }
}