package com.smartcommerce.inventory;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.inventory.reference.FakeReferenceChecker;
import com.smartcommerce.inventory.stock.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InventoryApiIntegrationTest extends PostgresIntegrationTest {

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final String keeperToken = TestJwt.warehouseKeeperToken(company);

    private ResultActions send(String token, UUID companyId, String key, String type, String quantity, UUID productId)
            throws Exception {
        String json = "{\"branchId\":\"%s\",\"productId\":\"%s\",\"type\":\"%s\",\"quantity\":%s}"
                .formatted(branch, productId, type, quantity);
        var request = post("/api/companies/{c}/inventory/movements", companyId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(json);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request);
    }

    private ResultActions send(String key, String type, String quantity) throws Exception {
        return send(keeperToken, company, key, type, quantity, product);
    }

    private ResultActions stock(String token, UUID companyId) throws Exception {
        return mockMvc.perform(get("/api/companies/{c}/inventory/stock?branchId={b}", companyId, branch)
                .header(HttpHeaders.AUTHORIZATION, bearer(token)));
    }

    @Test
    void sinTokenDa401() throws Exception {
        mockMvc.perform(get("/api/companies/{c}/inventory/stock?branchId={b}", company, branch))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/companies/{c}/inventory/movements", company)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unTokenFirmadoConOtraClaveDa401() throws Exception {
        stock(TestJwt.forgedToken(company), company).andExpect(status().isUnauthorized());
    }

    @Test
    void unCajeroLeePeroNoRegistraMovimientos() throws Exception {
        send("k1", "RECEIPT", "10").andExpect(status().isCreated());
        String cashier = TestJwt.cashierToken(company);

        stock(cashier, company).andExpect(status().isOk());
        send(cashier, company, "k2", "RECEIPT", "10", product).andExpect(status().isForbidden());

        assertThat(ledger(company, branch, product).movements()).isEqualTo(1);
    }

    @Test
    void unaEmpresaAjenaSeResponde404YNoEscribe() throws Exception {
        UUID other = UUID.randomUUID();

        stock(keeperToken, other).andExpect(status().isNotFound());
        send(keeperToken, other, "k1", "RECEIPT", "10", product).andExpect(status().isNotFound());

        assertThat(ledger(other, branch, product).movements()).isZero();
    }

    @Test
    void faltaLaClaveDeIdempotenciaDa400() throws Exception {
        send(keeperToken, company, null, "RECEIPT", "10", product).andExpect(status().isBadRequest());

        assertThat(ledger(company, branch, product).movements()).isZero();
    }

    @Test
    void unaEntradaSeAplicaYSuReintentoDevuelveElMismoMovimiento() throws Exception {
        String first = send("k1", "RECEIPT", "100").andExpect(status().isCreated())
                .andExpect(jsonPath("$.resultingQuantity").value(100.0))
                .andReturn().getResponse().getContentAsString();
        String retry = send("k1", "RECEIPT", "100").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String firstId = JsonPath.read(first, "$.id");
        String retryId = JsonPath.read(retry, "$.id");
        assertThat(retryId).isEqualTo(firstId);
        stock(keeperToken, company).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].quantity").value(100.0));
        assertThat(ledger(company, branch, product).movements()).isEqualTo(1);
    }

    @Test
    void laMismaClaveConOtraOperacionDa409() throws Exception {
        send("k1", "RECEIPT", "100").andExpect(status().isCreated());

        send("k1", "RECEIPT", "7").andExpect(status().isConflict());

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("100");
    }

    @Test
    void unaSalidaMayorQueElStockDa409YNoCambiaElSaldo() throws Exception {
        send("k1", "RECEIPT", "10").andExpect(status().isCreated());

        send("k2", "ISSUE", "11").andExpect(status().isConflict());
        send("k3", "ISSUE", "10").andExpect(status().isCreated())
                .andExpect(jsonPath("$.resultingQuantity").value(0.0));

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("0");
        assertThat(ledger(company, branch, product).movements()).isEqualTo(2);
    }

    @Test
    void unProductoInexistenteDa404YUnoInactivoSoloAdmiteSalidas() throws Exception {
        UUID missing = UUID.randomUUID();
        FakeReferenceChecker.markMissing(missing);
        send(keeperToken, company, "k1", "RECEIPT", "5", missing).andExpect(status().isNotFound());
        assertThat(ledger(company, branch, missing).movements()).isZero();

        send("k2", "RECEIPT", "10").andExpect(status().isCreated());
        FakeReferenceChecker.markInactive(product);
        send("k3", "RECEIPT", "5").andExpect(status().isConflict());
        send("k4", "ISSUE", "4").andExpect(status().isCreated());

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("6");
    }

    @Test
    void losDatosInvalidosDan400() throws Exception {
        send("k1", "RECEIPT", "-5").andExpect(status().isBadRequest());
        send("k2", "ISSUE", "0").andExpect(status().isBadRequest());
        send("k3", "ADJUSTMENT", "0").andExpect(status().isBadRequest());
        send("k4", "RECEIPT", "1.2345").andExpect(status().isBadRequest());
        send("k5", "TRANSFER", "5").andExpect(status().isBadRequest());

        assertThat(ledger(company, branch, product).movements()).isZero();
    }

    @Test
    void elHistorialSeListaDelMasRecienteAlMasAntiguoYSePagina() throws Exception {
        send("h-1", "RECEIPT", "10").andExpect(status().isCreated());
        send("h-2", "RECEIPT", "10").andExpect(status().isCreated());
        send("h-3", "ISSUE", "5").andExpect(status().isCreated());

        mockMvc.perform(get("/api/companies/{c}/inventory/movements?branchId={b}&productId={p}&size=2",
                        company, branch, product).header(HttpHeaders.AUTHORIZATION, bearer(keeperToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].idempotencyKey").value("h-3"))
                .andExpect(jsonPath("$[1].idempotencyKey").value("h-2"));
        mockMvc.perform(get("/api/companies/{c}/inventory/movements?branchId={b}&productId={p}&size=2&page=1",
                        company, branch, product).header(HttpHeaders.AUTHORIZATION, bearer(keeperToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].idempotencyKey").value("h-1"));
    }

    @Test
    void elAdministradorDePlataformaPuedeRegistrarEnCualquierEmpresa() throws Exception {
        send(TestJwt.platformAdminToken(), company, "k1", MovementType.RECEIPT.name(), "3", product)
                .andExpect(status().isCreated());

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("3");
    }
}