package com.smartcommerce.sales;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.sales.inventory.FakeInventoryClient.Fault;
import com.smartcommerce.sales.sale.SaleLineRequest;
import com.smartcommerce.sales.sale.SaleRequest;
import com.smartcommerce.sales.sale.SaleResult;
import com.smartcommerce.sales.sale.SaleStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaleVoidIntegrationTest extends PostgresIntegrationTest {

    private static final int THREADS = 32;
    private static final UUID P1 = new UUID(0, 1);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Caller cashier = cashierOf(company);
    private final Caller manager = new Caller(UUID.randomUUID(), company, false, Set.of("STORE_MANAGER"));

    @BeforeEach
    void prepare() {
        inventory.reset();
        priceRepo.upsert(company, P1, new BigDecimal("3.50"));
        inventory.setStock(company, branch, P1, "10");
    }

    private SaleResult sell(String key, String quantity) {
        return sales.create(cashier, company, key,
                new SaleRequest(branch, List.of(new SaleLineRequest(P1, new BigDecimal(quantity)))));
    }

    private UUID confirmedSale(String quantity) {
        SaleResult result = sell("k-" + UUID.randomUUID(), quantity);
        assertThat(result.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        return result.sale().id();
    }

    private static void assertConflict(Throwable error) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void anularRestauraElStockYUnSegundoIntentoNoDevuelveDosVeces() {
        UUID saleId = confirmedSale("4");
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("6");

        SaleResult voided = sales.voidSale(manager, company, saleId, "error de digitación");
        SaleResult again = sales.voidSale(manager, company, saleId, "otra vez");

        assertThat(voided.sale().status()).isEqualTo(SaleStatus.VOIDED);
        assertThat(again.sale().status()).isEqualTo(SaleStatus.VOIDED);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("10");
        assertThat(inventory.appliedBatches()).as("una salida y una devolución").isEqualTo(2);
        assertThat(inventory.calls()).as("el segundo intento no llama a inventario").isEqualTo(2);
    }

    @Test
    void siLaRespuestaDeLaDevolucionSePierdeLaAnulacionQuedaPendienteYSeCompletaSinDevolverDeMas() {
        UUID saleId = confirmedSale("4");
        inventory.injectFaults(Fault.LOST_RESPONSE);

        SaleResult first = sales.voidSale(manager, company, saleId, "x");

        assertThat(first.sale().status()).isEqualTo(SaleStatus.VOID_PENDING);
        assertThat(inventory.stockOf(company, branch, P1)).as("ya devuelto").isEqualByComparingTo("10");

        SaleResult second = sales.voidSale(manager, company, saleId, "x");

        assertThat(second.sale().status()).isEqualTo(SaleStatus.VOIDED);
        assertThat(inventory.stockOf(company, branch, P1)).as("sigue devuelto una sola vez").isEqualByComparingTo("10");
        assertThat(inventory.appliedBatches()).isEqualTo(2);
    }

    @Test
    void siElPedidoDeDevolucionSePierdeLaAnulacionQuedaPendienteYSeCompleta() {
        UUID saleId = confirmedSale("4");
        inventory.injectFaults(Fault.LOST_REQUEST);

        SaleResult first = sales.voidSale(manager, company, saleId, "x");

        assertThat(first.sale().status()).isEqualTo(SaleStatus.VOID_PENDING);
        assertThat(inventory.stockOf(company, branch, P1)).as("todavía no se devolvió").isEqualByComparingTo("6");

        SaleResult second = sales.voidSale(manager, company, saleId, "x");

        assertThat(second.sale().status()).isEqualTo(SaleStatus.VOIDED);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("10");
    }

    @Test
    void veinteAnulacionesSimultaneasDevuelvenElStockUnaSolaVez() throws Exception {
        UUID saleId = confirmedSale("4");

        List<Callable<SaleResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> sales.voidSale(manager, company, saleId, "x"));
        }
        List<Outcome<SaleResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().sale().status() == SaleStatus.VOIDED);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("10");
        assertThat(inventory.appliedBatches()).isEqualTo(2);
    }

    @Test
    void siInventarioRechazaLaDevolucionLaVentaVuelveAConfirmadaYElStockNoCambia() {
        UUID saleId = confirmedSale("4");
        inventory.rejectNextReturn("sin permiso");

        assertThatThrownBy(() -> sales.voidSale(manager, company, saleId, "x"))
                .satisfies(SaleVoidIntegrationTest::assertConflict);

        assertThat(sales.get(manager, company, saleId).status()).isEqualTo(SaleStatus.CONFIRMED);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("6");
    }

    @Test
    void soloSePuedeAnularUnaVentaConfirmada() {
        inventory.injectFaults(Fault.LOST_REQUEST);
        UUID pendingId = sell("pendiente", "1").sale().id();
        assertThat(sales.get(manager, company, pendingId).status()).isEqualTo(SaleStatus.PENDING);

        assertThatThrownBy(() -> sales.voidSale(manager, company, pendingId, "x"))
                .satisfies(SaleVoidIntegrationTest::assertConflict);

        inventory.setStock(company, branch, P1, "1");
        UUID rejectedId = sell("rechazada", "2").sale().id();
        assertThat(sales.get(manager, company, rejectedId).status()).isEqualTo(SaleStatus.REJECTED);

        assertThatThrownBy(() -> sales.voidSale(manager, company, rejectedId, "x"))
                .satisfies(SaleVoidIntegrationTest::assertConflict);
    }

    // ---- por HTTP, con JWT real ----

    @Test
    void anularPorHttpDa200YUnCajeroNoPuede() throws Exception {
        UUID saleId = confirmedSale("2");

        mockMvc.perform(post("/api/companies/{c}/sales/{s}/void", company, saleId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.cashierToken(company))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/companies/{c}/sales/{s}/void", company, saleId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.storeManagerToken(company))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOIDED"));

        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("10");
    }

    @Test
    void siInventarioFallaLaAnulacionPorHttpDa202YSeCompletaAlReintentar() throws Exception {
        UUID saleId = confirmedSale("2");
        String managerToken = TestJwt.storeManagerToken(company);
        inventory.injectFaults(Fault.LOST_REQUEST);

        mockMvc.perform(post("/api/companies/{c}/sales/{s}/void", company, saleId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VOID_PENDING"));
        mockMvc.perform(post("/api/companies/{c}/sales/{s}/void", company, saleId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOIDED"));
    }
}