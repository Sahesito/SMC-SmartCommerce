package com.smartcommerce.inventory;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.inventory.stock.IssueLine;
import com.smartcommerce.inventory.stock.IssueRequest;
import com.smartcommerce.inventory.stock.IssueResult;
import com.smartcommerce.inventory.stock.MovementType;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InventoryBatchIntegrationTest extends PostgresIntegrationTest {

    private static final int THREADS = 32;
    private static final UUID P1 = new UUID(0, 1); // se procesa primero
    private static final UUID P2 = new UUID(0, 2);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Caller keeper = keeperOf(company);

    private void seed(UUID product, String quantity) {
        inventory.record(keeper, company, "seed-" + product, request(branch, product, MovementType.RECEIPT, quantity));
    }

    private static IssueLine line(UUID product, String quantity) {
        return new IssueLine(product, new BigDecimal(quantity));
    }

    private IssueResult issue(String key, IssueLine... lines) {
        return inventory.issue(keeper, company, key, new IssueRequest(branch, "venta", List.of(lines)));
    }

    @Test
    void unaSalidaSinStockEnUnaLineaNoDescuentaNingunaLinea() {
        seed(P1, "10");
        seed(P2, "1");

        // P1 se procesa primero y alcanza; P2 no alcanza: la transacción completa debe revertirse.
        assertThatThrownBy(() -> issue("v1", line(P1, "5"), line(P2, "2")))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("10");
        assertThat(stockOf(company, branch, P2)).isEqualByComparingTo("1");
        assertThat(ledger(company, branch, P1).movements()).as("solo la entrada inicial").isEqualTo(1);
        assertThat(ledger(company, branch, P2).movements()).isEqualTo(1);
    }

    @Test
    void unaSalidaMultipleDescuentaTodasLasLineasYSuReintentoEsIdempotente() {
        seed(P1, "10");
        seed(P2, "10");

        IssueResult first = issue("v1", line(P1, "3"), line(P2, "4"));
        IssueResult retry = issue("v1", line(P1, "3"), line(P2, "4"));

        assertThat(first.created()).isTrue();
        assertThat(retry.created()).isFalse();
        assertThat(retry.movements().stream().map(m -> m.id()).collect(Collectors.toSet()))
                .isEqualTo(first.movements().stream().map(m -> m.id()).collect(Collectors.toSet()));
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("7");
        assertThat(stockOf(company, branch, P2)).isEqualByComparingTo("6");
        assertThat(ledger(company, branch, P1).movements()).as("entrada + 1 salida").isEqualTo(2);
    }

    @Test
    void cincuentaVentasSimultaneasDeLaUltimaUnidadTienenUnaSolaGanadora() throws Exception {
        seed(P1, "1");
        seed(P2, "1");

        List<Callable<IssueResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String key = "venta-" + i;
            tasks.add(() -> issue(key, line(P1, "1"), line(P2, "1")));
        }
        List<Outcome<IssueResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes.stream().filter(o -> o.ok() && o.value().created()).count()).as("ganadoras").isEqualTo(1);
        assertThat(outcomes.stream().filter(Outcome::conflict).count()).as("rechazadas").isEqualTo(49);
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("0");
        assertThat(stockOf(company, branch, P2)).isEqualByComparingTo("0");
        assertThat(ledger(company, branch, P1).movements()).as("entrada + 1 salida").isEqualTo(2);
    }

    @Test
    void lotesConLasLineasEnOrdenOpuestoNoSeBloqueanEntreSi() throws Exception {
        seed(P1, "1000");
        seed(P2, "1000");

        List<Callable<IssueResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            String direct = "directo-" + i;
            String opposite = "opuesto-" + i;
            tasks.add(() -> issue(direct, line(P1, "1"), line(P2, "1")));
            tasks.add(() -> issue(opposite, line(P2, "1"), line(P1, "1")));
        }
        Collections.shuffle(tasks);
        List<Outcome<IssueResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).as("ningún interbloqueo ni otro error").allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().created());
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("800");
        assertThat(stockOf(company, branch, P2)).isEqualByComparingTo("800");
        assertThat(ledger(company, branch, P1).movements()).isEqualTo(201);
    }

    @Test
    void elMismoLoteEnParaleloConStockJustoSeAplicaUnaSolaVez() throws Exception {
        seed(P1, "1");

        List<Callable<IssueResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> issue("venta-unica", line(P1, "1")));
        }
        List<Outcome<IssueResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).isEqualTo(1);
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("0");
        assertThat(ledger(company, branch, P1).movements()).isEqualTo(2);
    }

    // ---- por HTTP, con JWT real ----

    private String bodyFor(UUID... products) {
        String lines = Arrays.stream(products)
                .map(p -> "{\"productId\":\"%s\",\"quantity\":2}".formatted(p))
                .collect(Collectors.joining(","));
        return "{\"branchId\":\"%s\",\"reason\":\"venta\",\"lines\":[%s]}".formatted(branch, lines);
    }

    private ResultActions postIssue(String token, UUID companyId, String key, String body) throws Exception {
        var request = post("/api/companies/{c}/inventory/issues", companyId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request);
    }

    @Test
    void laSalidaMultipleSeAplicaPorHttpYSuReintentoDevuelveLosMismosMovimientos() throws Exception {
        seed(P1, "10");
        seed(P2, "10");
        String token = TestJwt.warehouseKeeperToken(company);

        String first = postIssue(token, company, "v-http", bodyFor(P1, P2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        String retry = postIssue(token, company, "v-http", bodyFor(P1, P2))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<String> firstIds = JsonPath.read(first, "$[*].id");
        List<String> retryIds = JsonPath.read(retry, "$[*].id");
        assertThat(retryIds).containsExactlyInAnyOrderElementsOf(firstIds);
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("8");
        assertThat(stockOf(company, branch, P2)).isEqualByComparingTo("8");
    }

    @Test
    void unCajeroPuedeSacarStockPorLaSalidaMultiplePeroNoPorMovimientos() throws Exception {
        seed(P1, "10");
        String cashier = TestJwt.cashierToken(company);

        postIssue(cashier, company, "v1", bodyFor(P1)).andExpect(status().isCreated());
        mockMvc.perform(post("/api/companies/{c}/inventory/movements", company)
                        .header(HttpHeaders.AUTHORIZATION, bearer(cashier))
                        .header("Idempotency-Key", "m1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"branchId\":\"%s\",\"productId\":\"%s\",\"type\":\"RECEIPT\",\"quantity\":5}"
                                .formatted(branch, P1)))
                .andExpect(status().isForbidden());

        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("8");
    }

    @Test
    void unAuditorNoPuedeSacarStockPorLaSalidaMultiple() throws Exception {
        seed(P1, "10");

        postIssue(TestJwt.auditorToken(company), company, "v1", bodyFor(P1)).andExpect(status().isForbidden());

        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("10");
    }

    @Test
    void unaSalidaMultipleSinLineasOSinClaveDa400() throws Exception {
        String token = TestJwt.warehouseKeeperToken(company);

        postIssue(token, company, "v1", "{\"branchId\":\"" + branch + "\",\"lines\":[]}")
                .andExpect(status().isBadRequest());
        postIssue(token, company, null, bodyFor(P1)).andExpect(status().isBadRequest());
    }

    @Test
    void unaSalidaMultipleEnOtraEmpresaDa404() throws Exception {
        UUID other = UUID.randomUUID();

        postIssue(TestJwt.warehouseKeeperToken(company), other, "v1", bodyFor(P1)).andExpect(status().isNotFound());

        assertThat(ledger(other, branch, P1).movements()).isZero();
    }
}