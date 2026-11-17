package com.smartcommerce.identity;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.identity.access.Membership;
import com.smartcommerce.identity.access.Role;
import com.smartcommerce.identity.access.UserAccount;
import com.smartcommerce.identity.common.ActiveStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MemberManagementIntegrationTest extends PostgresIntegrationTest {

    private static final String INITIAL_PASSWORD = "ClaveInicial2026";
    private static final String NEW_PASSWORD = "ClaveNueva2026x";

    private UUID companyA;
    private UUID companyB;
    private UUID branchA1;
    private UUID branchB1;
    private String adminAEmail;
    private String cashierAEmail;
    private String adminBEmail;
    private String memberBEmail;
    private String tokenAdminA;
    private String tokenCashierA;
    private UUID membershipOfMemberB;

    @BeforeAll
    void setUp() throws Exception {
        String suffix = unique();
        String platform = platformToken();
        companyA = createCompany(platform, "Usuarios A " + suffix, "UA" + suffix);
        companyB = createCompany(platform, "Usuarios B " + suffix, "UB" + suffix);
        branchA1 = createBranch(platform, companyA, "A1", "Sucursal A1");
        branchB1 = createBranch(platform, companyB, "B1", "Sucursal B1");

        adminAEmail = "admin-a-" + suffix + "@test.local";
        cashierAEmail = "cajero-a-" + suffix + "@test.local";
        adminBEmail = "admin-b-" + suffix + "@test.local";
        memberBEmail = "miembro-b-" + suffix + "@test.local";
        createMember(adminAEmail, "COMPANY_ADMIN", companyA);
        createMember(cashierAEmail, "CASHIER", companyA);
        createMember(adminBEmail, "COMPANY_ADMIN", companyB);
        UserAccount memberB = createUser(memberBEmail);
        addMembership(memberB, "CASHIER", companyB);
        membershipOfMemberB = memberships.findByUserIdAndStatus(memberB.getId(), ActiveStatus.ACTIVE)
                .get(0).getId();

        tokenAdminA = accessToken(adminAEmail, MEMBER_PASSWORD);
        tokenCashierA = accessToken(cashierAEmail, MEMBER_PASSWORD);
    }

    @Test
    void elAdministradorCreaUnUsuarioConRolYSucursalYElUsuarioPuedeIniciarSesion() throws Exception {
        String email = "nuevo-" + unique() + "@test.local";

        createUserViaApi(tokenAdminA, companyA, email, "CASHIER", branchA1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.roleCode").value("CASHIER"))
                .andExpect(jsonPath("$.branchId").value(branchA1.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        String token = accessToken(email, INITIAL_PASSWORD);
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(companyA.toString()))
                .andExpect(jsonPath("$.roles[0]").value("CASHIER"))
                .andExpect(jsonPath("$.platformAdmin").value(false));
    }

    @Test
    void laContrasenaInicialSeGuardaConHash() throws Exception {
        String email = "hash-" + unique() + "@test.local";
        createUserViaApi(tokenAdminA, companyA, email, "CASHIER", null).andExpect(status().isCreated());

        UserAccount saved = users.findByEmailIgnoreCase(email).orElseThrow();
        assertThat(saved.getPasswordHash()).isNotEqualTo(INITIAL_PASSWORD).startsWith("$2");
        assertThat(encoder.matches(INITIAL_PASSWORD, saved.getPasswordHash())).isTrue();
    }

    @Test
    void noSePuedenCrearUsuariosEnOtraEmpresa() throws Exception {
        String email = "intruso-" + unique() + "@test.local";

        createUserViaApi(tokenAdminA, companyB, email, "CASHIER", null).andExpect(status().isNotFound());

        assertThat(users.findByEmailIgnoreCase(email)).isEmpty();
    }

    @Test
    void noSePuedeAsignarUnaSucursalDeOtraEmpresa() throws Exception {
        String email = "sucursal-ajena-" + unique() + "@test.local";

        createUserViaApi(tokenAdminA, companyA, email, "CASHIER", branchB1).andExpect(status().isNotFound());

        assertThat(users.findByEmailIgnoreCase(email)).isEmpty();
    }

    @Test
    void elListadoSoloMuestraLosUsuariosDeLaPropiaEmpresa() throws Exception {
        String body = mockMvc.perform(get("/api/companies/{id}/users", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        List<String> emails = JsonPath.read(body, "$[*].email");
        assertThat(emails).contains(adminAEmail, cashierAEmail).doesNotContain(adminBEmail, memberBEmail);

        mockMvc.perform(get("/api/companies/{id}/users", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void unCajeroNoPuedeListarNiCrearUsuarios() throws Exception {
        String email = "cajero-crea-" + unique() + "@test.local";

        mockMvc.perform(get("/api/companies/{id}/users", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenCashierA)))
                .andExpect(status().isForbidden());
        createUserViaApi(tokenCashierA, companyA, email, "CASHIER", null).andExpect(status().isForbidden());

        assertThat(users.findByEmailIgnoreCase(email)).isEmpty();
    }

    @Test
    void noSePuedenModificarMembresiasDeOtraEmpresa() throws Exception {
        putMembership(tokenAdminA, companyB, membershipOfMemberB, "COMPANY_ADMIN", null, "ACTIVE")
                .andExpect(status().isNotFound());
        // Con el id de su propia empresa en la ruta pero una membresía ajena:
        putMembership(tokenAdminA, companyA, membershipOfMemberB, "COMPANY_ADMIN", null, "ACTIVE")
                .andExpect(status().isNotFound());

        Membership unchanged = memberships.findById(membershipOfMemberB).orElseThrow();
        Role cashier = roles.findByCode("CASHIER").orElseThrow();
        assertThat(unchanged.getRoleId()).isEqualTo(cashier.getId());
        assertThat(unchanged.getStatus()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void elCorreoRepetidoDa409SinImportarLasMayusculas() throws Exception {
        String email = "repetido-" + unique() + "@test.local";
        createUserViaApi(tokenAdminA, companyA, email, "CASHIER", null).andExpect(status().isCreated());

        createUserViaApi(tokenAdminA, companyA, email.toUpperCase(), "CASHIER", null)
                .andExpect(status().isConflict());
    }

    @Test
    void unRolDesconocidoDa400() throws Exception {
        createUserViaApi(tokenAdminA, companyA, "rol-" + unique() + "@test.local", "NO_EXISTE", null)
                .andExpect(status().isBadRequest());
    }

    @Test
    void laEmpresaConservaSiempreUnAdministradorActivo() throws Exception {
        CompanyWithAdmin ctx = companyWithAdmin();

        // El único administrador no puede degradarse ni desactivarse.
        putMembership(ctx.token(), ctx.companyId(), ctx.adminMembershipId(), "CASHIER", null, "ACTIVE")
                .andExpect(status().isConflict());
        putMembership(ctx.token(), ctx.companyId(), ctx.adminMembershipId(), "COMPANY_ADMIN", null, "INACTIVE")
                .andExpect(status().isConflict());

        // Con un segundo administrador activo, sí puede.
        createUserViaApi(ctx.token(), ctx.companyId(), "segundo-" + unique() + "@test.local",
                "COMPANY_ADMIN", null).andExpect(status().isCreated());
        putMembership(ctx.token(), ctx.companyId(), ctx.adminMembershipId(), "CASHIER", null, "ACTIVE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roleCode").value("CASHIER"));
    }

    @Test
    void desactivarUnaMembresiaCierraSusSesionesYBloqueaElLogin() throws Exception {
        CompanyWithAdmin ctx = companyWithAdmin();
        String email = "baja-" + unique() + "@test.local";
        createUserViaApi(ctx.token(), ctx.companyId(), email, "CASHIER", null).andExpect(status().isCreated());
        String refreshToken = refreshTokenOf(login(email, INITIAL_PASSWORD, null).andExpect(status().isOk()));

        UserAccount user = users.findByEmailIgnoreCase(email).orElseThrow();
        UUID membershipId = memberships.findByUserIdAndStatus(user.getId(), ActiveStatus.ACTIVE).get(0).getId();
        putMembership(ctx.token(), ctx.companyId(), membershipId, "CASHIER", null, "INACTIVE")
                .andExpect(status().isOk());

        refresh(refreshToken).andExpect(status().isUnauthorized());
        login(email, INITIAL_PASSWORD, null).andExpect(status().isForbidden());
    }

    @Test
    void cambiarLaContrasenaExigeLaActualYCierraLasSesiones() throws Exception {
        CompanyWithAdmin ctx = companyWithAdmin();
        String email = "clave-" + unique() + "@test.local";
        createUserViaApi(ctx.token(), ctx.companyId(), email, "CASHIER", null).andExpect(status().isCreated());
        String body = login(email, INITIAL_PASSWORD, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(body, "$.accessToken");
        String refreshToken = JsonPath.read(body, "$.refreshToken");

        changePassword(access, "incorrecta1234", NEW_PASSWORD).andExpect(status().isBadRequest());
        changePassword(access, INITIAL_PASSWORD, "corta").andExpect(status().isBadRequest());
        changePassword(access, INITIAL_PASSWORD, INITIAL_PASSWORD).andExpect(status().isBadRequest());
        changePassword(access, INITIAL_PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent());

        login(email, INITIAL_PASSWORD, null).andExpect(status().isUnauthorized());
        login(email, NEW_PASSWORD, null).andExpect(status().isOk());
        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    // ---- ayudantes ----

    private record CompanyWithAdmin(UUID companyId, UUID adminMembershipId, String token) {
    }

    private CompanyWithAdmin companyWithAdmin() throws Exception {
        UUID company = createCompany(platformToken(), "Empresa " + unique(), "U" + unique());
        String email = "admin-" + unique() + "@test.local";
        UserAccount admin = createUser(email);
        addMembership(admin, "COMPANY_ADMIN", company);
        UUID membershipId = memberships.findByUserIdAndStatus(admin.getId(), ActiveStatus.ACTIVE).get(0).getId();
        return new CompanyWithAdmin(company, membershipId, accessToken(email, MEMBER_PASSWORD));
    }

    private ResultActions createUserViaApi(String token, UUID companyId, String email, String roleCode,
                                           UUID branchId) throws Exception {
        String branch = branchId == null ? "" : ",\"branchId\":\"" + branchId + "\"";
        String json = "{\"email\":\"%s\",\"fullName\":\"Usuario de prueba\",\"password\":\"%s\",\"roleCode\":\"%s\"%s}"
                .formatted(email, INITIAL_PASSWORD, roleCode, branch);
        return mockMvc.perform(post("/api/companies/{id}/users", companyId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions putMembership(String token, UUID companyId, UUID membershipId, String roleCode,
                                        UUID branchId, String status) throws Exception {
        String branch = branchId == null ? "null" : "\"" + branchId + "\"";
        String json = "{\"roleCode\":\"%s\",\"branchId\":%s,\"status\":\"%s\"}".formatted(roleCode, branch, status);
        return mockMvc.perform(put("/api/companies/{c}/memberships/{m}", companyId, membershipId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions changePassword(String token, String current, String next) throws Exception {
        return mockMvc.perform(post("/api/auth/change-password")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(current, next)));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"%s\"}".formatted(refreshToken)));
    }

    private String refreshTokenOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.refreshToken");
    }
}