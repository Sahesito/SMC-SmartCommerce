package com.smartcommerce.identity;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.identity.organization.BranchRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantIsolationIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private BranchRepository branches;

    private String adminEmailA;
    private UUID companyA;
    private UUID companyB;
    private UUID branchA1;
    private UUID branchB1;
    private String tokenPlatform;
    private String tokenAdminA;
    private String tokenCashierA;

    @BeforeAll
    void setUp() throws Exception {
        String suffix = unique();
        tokenPlatform = platformToken();
        companyA = createCompany(tokenPlatform, "Empresa A " + suffix, "TA" + suffix);
        companyB = createCompany(tokenPlatform, "Empresa B " + suffix, "TB" + suffix);
        branchA1 = createBranch(tokenPlatform, companyA, "A1", "Sucursal A1");
        branchB1 = createBranch(tokenPlatform, companyB, "B1", "Sucursal B1");

        adminEmailA = "admin-a-" + suffix + "@test.local";
        createMember(adminEmailA, "COMPANY_ADMIN", companyA);
        createMember("cajero-a-" + suffix + "@test.local", "CASHIER", companyA);

        tokenAdminA = accessToken(adminEmailA, MEMBER_PASSWORD);
        tokenCashierA = accessToken("cajero-a-" + suffix + "@test.local", MEMBER_PASSWORD);
    }

    @Test
    void elAdministradorDeEmpresaVeSoloLasSucursalesDeSuEmpresa() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/branches", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(branchA1.toString()));
    }

    @Test
    void unaEmpresaAjenaSeResponde404() throws Exception {
        mockMvc.perform(get("/api/companies/{id}", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/companies/{id}/branches", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void unaSucursalAjenaNoSeAlcanzaPorNingunaRuta() throws Exception {
        mockMvc.perform(get("/api/companies/{c}/branches/{b}", companyB, branchB1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
        // Con el id de su propia empresa en la ruta pero una sucursal ajena:
        mockMvc.perform(get("/api/companies/{c}/branches/{b}", companyA, branchB1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void noSePuedeCrearNiModificarDatosDeOtraEmpresa() throws Exception {
        String createBody = "{\"code\":\"HACK\",\"name\":\"Intrusa\"}";
        String updateBody = "{\"code\":\"B1\",\"name\":\"Renombrada por intruso\"}";

        mockMvc.perform(post("/api/companies/{id}/branches", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA))
                        .contentType(MediaType.APPLICATION_JSON).content(createBody))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/companies/{c}/branches/{b}", companyB, branchB1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA))
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/companies/{c}/branches/{b}", companyA, branchB1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA))
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isNotFound());

        // Comprobación directa en la base de datos: nada cambió.
        assertThat(branches.findByCompanyId(companyB)).hasSize(1);
        assertThat(branches.findByIdAndCompanyId(branchB1, companyB).orElseThrow().getName())
                .isEqualTo("Sucursal B1");
    }

    @Test
    void elListadoDeEmpresasSoloMuestraLaPropia() throws Exception {
        mockMvc.perform(get("/api/companies").header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(companyA.toString()));
    }

    @Test
    void unCajeroLeePeroNoEscribe() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/branches", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenCashierA)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/companies/{id}/branches", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenCashierA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"NUEVA\",\"name\":\"Nueva\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void soloElAdministradorDePlataformaCreaEmpresas() throws Exception {
        mockMvc.perform(post("/api/companies")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Empresa pirata\",\"taxId\":\"TX" + unique() + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void elAdministradorDePlataformaVeTodasLasEmpresas() throws Exception {
        String body = mockMvc.perform(get("/api/companies")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenPlatform)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        int total = JsonPath.read(body, "$.length()");
        assertThat(total).isGreaterThanOrEqualTo(2);

        mockMvc.perform(get("/api/companies/{id}/branches", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenPlatform)))
                .andExpect(status().isOk());
    }

    @Test
    void sinTokenOConTokenInvalidoSeResponde401() throws Exception {
        mockMvc.perform(get("/api/companies")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/companies").header(HttpHeaders.AUTHORIZATION, bearer("abc.def.ghi")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unTokenManipuladoParaOtraEmpresaSeRechazaPorLaFirma() throws Exception {
        String[] parts = tokenAdminA.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace(companyA.toString(), companyB.toString());
        assertThat(payload).contains(companyB.toString());
        String forged = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        mockMvc.perform(get("/api/companies/{id}/branches", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(forged)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void elLoginNoEmiteTokensParaUnaEmpresaAjena() throws Exception {
        login(adminEmailA, MEMBER_PASSWORD, companyB).andExpect(status().isForbidden());
    }
}