package com.smartcommerce.inventory;

import com.smartcommerce.inventory.stock.IssueLine;
import com.smartcommerce.inventory.stock.IssueRequest;
import com.smartcommerce.inventory.stock.IssueResult;
import com.smartcommerce.inventory.stock.MovementType;
import com.smartcommerce.platform.security.Caller;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InventoryReturnIntegrationTest extends PostgresIntegrationTest {

    private static final int THREADS = 32;
    private static final UUID P1 = new UUID(0, 1);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Caller keeper = keeperOf(company);

    private void seed(String quantity) {
        inventory.record(keeper, company, "seed", request(branch, P1, MovementType.RECEIPT, quantity));
    }

    private IssueResult issue(String key, String quantity) {
        return inventory.issue(keeper, company, key,
                new IssueRequest(branch, "venta", List.of(new IssueLine(P1, new BigDecimal(quantity)))));
    }

    private IssueResult giveBack(String key, String quantity) {
        return inventory.returnStock(keeper, company, key,
                new IssueRequest(branch, "devolucion", List.of(new IssueLine(P1, new BigDecimal(quantity)))));
    }

    @Test
    void unaDevolucionRestauraElStockYSuReintentoEsIdempotente() {
        seed("10");
        issue("s1", "4");

        IssueResult first = giveBack("d1", "4");
        IssueResult retry = giveBack("d1", "4");

        assertThat(first.created()).isTrue();
        assertThat(retry.created()).isFalse();
        assertThat(retry.movements().get(0).id()).isEqualTo(first.movements().get(0).id());
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("10");
        Ledger ledger = ledger(company, branch, P1);
        assertThat(ledger.movements()).as("entrada + salida + devolución").isEqualTo(3);
        assertThat(ledger.netDelta()).isEqualByComparingTo("10");
    }

    @Test
    void veinteDevolucionesConLaMismaClaveSumanUnaSolaVez() throws Exception {
        seed("10");
        issue("s1", "10");

        List<Callable<IssueResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> giveBack("d-unica", "10"));
        }
        List<Outcome<IssueResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).as("aplicadas").isEqualTo(1);
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("10");
        assertThat(ledger(company, branch, P1).movements()).isEqualTo(3);
    }

    @Test
    void salidasYDevolucionesConcurrentesMantienenElSaldoYElLibroConsistentes() throws Exception {
        seed("100");

        List<Callable<IssueResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String issueKey = "salida-" + i;
            String returnKey = "devolucion-" + i;
            tasks.add(() -> issue(issueKey, "1"));
            tasks.add(() -> giveBack(returnKey, "1"));
        }
        Collections.shuffle(tasks);
        List<Outcome<IssueResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().created());
        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("100");
        Ledger ledger = ledger(company, branch, P1);
        assertThat(ledger.movements()).isEqualTo(101);
        assertThat(ledger.netDelta()).isEqualByComparingTo("100");
        assertThat(ledger.lowestBalance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
    }

    // ---- por HTTP, con JWT real ----

    private String bodyFor(String quantity) {
        return "{\"branchId\":\"%s\",\"reason\":\"devolucion\",\"lines\":[{\"productId\":\"%s\",\"quantity\":%s}]}"
                .formatted(branch, P1, quantity);
    }

    private ResultActions postReturn(String token, String key, String body) throws Exception {
        return mockMvc.perform(post("/api/companies/{c}/inventory/returns", company)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void unEncargadoDeTiendaDevuelveStockPorHttpYElReintentoDa200() throws Exception {
        String manager = TestJwt.storeManagerToken(company);

        postReturn(manager, "d-http", bodyFor("2")).andExpect(status().isCreated());
        postReturn(manager, "d-http", bodyFor("2")).andExpect(status().isOk());

        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("2");
    }

    @Test
    void unCajeroNoPuedeDevolverStock() throws Exception {
        postReturn(TestJwt.cashierToken(company), "d-http", bodyFor("2")).andExpect(status().isForbidden());

        assertThat(stockOf(company, branch, P1)).isEqualByComparingTo("0");
    }

    @Test
    void elTipoReturnPorMovimientosDa400() throws Exception {
        mockMvc.perform(post("/api/companies/{c}/inventory/movements", company)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.warehouseKeeperToken(company)))
                        .header("Idempotency-Key", "m1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"branchId\":\"%s\",\"productId\":\"%s\",\"type\":\"RETURN\",\"quantity\":5}"
                                .formatted(branch, P1)))
                .andExpect(status().isBadRequest());

        assertThat(ledger(company, branch, P1).movements()).isZero();
    }
}