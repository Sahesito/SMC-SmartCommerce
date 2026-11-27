package com.smartcommerce.catalog;

import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Aplicación completa, seguridad real (JWKS falso) y un único PostgreSQL 17 compartido por las clases. */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.cloud.service-registry.auto-registration.enabled=false"
})
@AutoConfigureMockMvc
abstract class PostgresIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("smartcommerce.jwt.jwk-set-uri", TestJwt::jwksUri);
    }

    @Autowired
    protected MockMvc mockMvc;

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected static UUID idOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        return UUID.fromString(id);
    }

    protected ResultActions postJson(String token, String url, String json) throws Exception {
        return mockMvc.perform(post(url)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    protected ResultActions createCategory(String token, UUID companyId, String name) throws Exception {
        return postJson(token, "/api/companies/" + companyId + "/categories",
                "{\"name\":\"%s\"}".formatted(name));
    }

    protected UUID createCategoryOk(String token, UUID companyId, String name) throws Exception {
        return idOf(createCategory(token, companyId, name).andExpect(status().isCreated()));
    }

    protected ResultActions createProduct(String token, UUID companyId, String sku, String name,
                                          UUID categoryId) throws Exception {
        String category = categoryId == null ? "" : ",\"categoryId\":\"" + categoryId + "\"";
        String json = "{\"sku\":\"%s\",\"name\":\"%s\",\"unit\":\"UNIT\"%s}".formatted(sku, name, category);
        return postJson(token, "/api/companies/" + companyId + "/products", json);
    }

    protected UUID createProductOk(String token, UUID companyId, String sku, String name,
                                   UUID categoryId) throws Exception {
        return idOf(createProduct(token, companyId, sku, name, categoryId).andExpect(status().isCreated()));
    }
}