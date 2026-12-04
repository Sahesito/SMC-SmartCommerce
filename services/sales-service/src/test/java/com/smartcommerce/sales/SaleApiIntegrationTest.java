package com.smartcommerce.sales;

import com.smartcommerce.sales.inventory.FakeInventoryClient.Fault;
import com.smartcommerce.sales.reference.FakeReferenceChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaleApiIntegrationTest extends PostgresIntegrationTest {

    private static final UUID P1 = new UUID(0, 1);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final String cashier = TestJwt.cashierToken(company);

    @BeforeEach
    void prepare() {
        inventory.reset();
        priceRepo.upsert(company, P1, new BigDecimal("3.50"));
    }

    private String saleBody(String quantity) {
        return "{\"branchId\":\"%s\",\"lines\":[{\"productId\":\"%s\",\"quantity\":%s}]}"
                .formatted(branch, P1, quantity);
    }

    private ResultActions postSale(String token, UUID companyId, String key, String body) throws Exception {
        var request = post("/api/companies/{c}/sales", companyId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request);
    }

    private ResultActions getAs(String token, String url, Object... variables) throws Exception {
        return mockMvc.perform(get(url, variables).header(HttpHeaders.AUTHORIZATION, bearer(token)));
    }

    @Test
    void sinTokenOConFirmaAjenaDa401() throws Exception {
        mockMvc.perform(get("/api/companies/{c}/sales", company)).andExpect(status().isUnauthorized());
        getAs(TestJwt.forgedToken(company), "/api/companies/{c}/sales", company)
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unCajeroVendeYElReintentoDevuelveLaMismaVenta() throws Exception {
        inventory.setStock(company, branch, P1, "10");

        String id = idOf(postSale(cashier, company, "k1", saleBody("2")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.total").value(7.0)));
        String retryId = idOf(postSale(cashier, company, "k1", saleBody("2")).andExpect(status().isOk()));

        assertThat(retryId).isEqualTo(id);
        assertThat(countSales(company)).isEqualTo(1);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("8");
    }

    @Test
    void unaVentaSinStockDa409ConLaVentaRechazadaEnElCuerpo() throws Exception {
        inventory.setStock(company, branch, P1, "1");

        postSale(cashier, company, "k1", saleBody("2")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").exists());
    }

    @Test
    void siInventarioFallaLaVentaQuedaPendienteConHttp202YSeConfirmaDespues() throws Exception {
        inventory.setStock(company, branch, P1, "10");
        inventory.injectFaults(Fault.LOST_REQUEST);

        String id = idOf(postSale(cashier, company, "k1", saleBody("2")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING")));

        mockMvc.perform(post("/api/companies/{c}/sales/{s}/confirm", company, id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(cashier)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("8");
    }

    @Test
    void unAuditorLeePeroNoVende() throws Exception {
        String auditor = TestJwt.auditorToken(company);

        postSale(auditor, company, "k1", saleBody("1")).andExpect(status().isForbidden());
        getAs(auditor, "/api/companies/{c}/sales", company).andExpect(status().isOk());

        assertThat(countSales(company)).isZero();
    }

    @Test
    void unaEmpresaAjenaSeResponde404YNoEscribe() throws Exception {
        UUID other = UUID.randomUUID();
        inventory.setStock(company, branch, P1, "10");
        String id = idOf(postSale(cashier, company, "k1", saleBody("1")).andExpect(status().isCreated()));

        postSale(cashier, other, "k2", saleBody("1")).andExpect(status().isNotFound());
        getAs(TestJwt.cashierToken(other), "/api/companies/{c}/sales/{s}", company, id)
                .andExpect(status().isNotFound());

        assertThat(countSales(other)).isZero();
    }

    @Test
    void losDatosInvalidosDan400() throws Exception {
        postSale(cashier, company, null, saleBody("1")).andExpect(status().isBadRequest());
        postSale(cashier, company, "k1", "{\"branchId\":\"" + branch + "\",\"lines\":[]}")
                .andExpect(status().isBadRequest());
        postSale(cashier, company, "k2", saleBody("0")).andExpect(status().isBadRequest());
        postSale(cashier, company, "k3", saleBody("-1")).andExpect(status().isBadRequest());
        postSale(cashier, company, "k4", saleBody("1.2345")).andExpect(status().isBadRequest());

        assertThat(countSales(company)).isZero();
        assertThat(inventory.calls()).isZero();
    }

    @Test
    void soloElAdministradorFijaPreciosYElProductoDebeExistir() throws Exception {
        String admin = TestJwt.companyAdminToken(company);
        UUID missing = UUID.randomUUID();
        FakeReferenceChecker.markProductMissing(missing);
        String body = "{\"unitPrice\":4.25}";

        mockMvc.perform(put("/api/companies/{c}/prices/{p}", company, P1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(cashier))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/companies/{c}/prices/{p}", company, P1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unitPrice").value(4.25));
        mockMvc.perform(put("/api/companies/{c}/prices/{p}", company, missing)
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    @Test
    void elListadoSePaginaDelMasRecienteAlMasAntiguo() throws Exception {
        inventory.setStock(company, branch, P1, "100");
        String id1 = idOf(postSale(cashier, company, "s1", saleBody("1")).andExpect(status().isCreated()));
        String id2 = idOf(postSale(cashier, company, "s2", saleBody("1")).andExpect(status().isCreated()));
        String id3 = idOf(postSale(cashier, company, "s3", saleBody("1")).andExpect(status().isCreated()));

        getAs(cashier, "/api/companies/{c}/sales?size=2", company).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(id3))
                .andExpect(jsonPath("$[1].id").value(id2));
        getAs(cashier, "/api/companies/{c}/sales?size=2&page=1", company).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(id1));
    }
}