package com.smartcommerce.identity;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.identity.access.Membership;
import com.smartcommerce.identity.access.MembershipRepository;
import com.smartcommerce.identity.access.Role;
import com.smartcommerce.identity.access.RoleRepository;
import com.smartcommerce.identity.access.UserAccount;
import com.smartcommerce.identity.access.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base de las pruebas de integración: aplicación completa, seguridad real y un único
 * PostgreSQL 17 en Docker compartido por todas las clases (se inicia una vez).
 */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.cloud.service-registry.auto-registration.enabled=false",
        "smartcommerce.bootstrap.admin-email=" + PostgresIntegrationTest.ADMIN_EMAIL,
        "smartcommerce.bootstrap.admin-password=" + PostgresIntegrationTest.ADMIN_PASSWORD
})
@AutoConfigureMockMvc
abstract class PostgresIntegrationTest {

    static final String ADMIN_EMAIL = "admin@test.local";
    static final String ADMIN_PASSWORD = "AdminTest2026";
    static final String MEMBER_PASSWORD = "Miembro2026Seg";

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected UserAccountRepository users;
    @Autowired
    protected RoleRepository roles;
    @Autowired
    protected MembershipRepository memberships;
    @Autowired
    protected PasswordEncoder encoder;

    protected static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected ResultActions login(String email, String password, UUID companyId) throws Exception {
        String company = companyId == null ? "" : ",\"companyId\":\"" + companyId + "\"";
        String json = "{\"email\":\"%s\",\"password\":\"%s\"%s}".formatted(email, password, company);
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected String accessToken(String email, String password) throws Exception {
        String body = login(email, password, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    protected String platformToken() throws Exception {
        return accessToken(ADMIN_EMAIL, ADMIN_PASSWORD);
    }

    protected UUID createCompany(String platformToken, String name, String taxId) throws Exception {
        String body = mockMvc.perform(post("/api/companies")
                        .header(HttpHeaders.AUTHORIZATION, bearer(platformToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\",\"taxId\":\"%s\"}".formatted(name, taxId)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        return UUID.fromString(id);
    }

    protected UUID createBranch(String token, UUID companyId, String code, String name) throws Exception {
        String body = mockMvc.perform(post("/api/companies/{id}/branches", companyId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"%s\",\"name\":\"%s\"}".formatted(code, name)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        return UUID.fromString(id);
    }

    protected UserAccount createUser(String email) {
        return users.save(new UserAccount(email, encoder.encode(MEMBER_PASSWORD), "Usuario de prueba"));
    }

    protected void addMembership(UserAccount user, String roleCode, UUID companyId) {
        Role role = roles.findByCode(roleCode).orElseThrow();
        memberships.save(new Membership(user.getId(), companyId, null, role.getId()));
    }

    protected void createMember(String email, String roleCode, UUID companyId) {
        addMembership(createUser(email), roleCode, companyId);
    }
}