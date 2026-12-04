package com.smartcommerce.sales;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.sales.inventory.FakeInventoryClient.Fault;
import com.smartcommerce.sales.sale.SaleLineRequest;
import com.smartcommerce.sales.sale.SaleRequest;
import com.smartcommerce.sales.sale.SaleResponse;
import com.smartcommerce.sales.sale.SaleResult;
import com.smartcommerce.sales.sale.SaleStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SaleFlowIntegrationTest extends PostgresIntegrationTest {

    private static final int THREADS = 32;
    private static final UUID P1 = new UUID(0, 1);
    private static final UUID P2 = new UUID(0, 2);
    private static final UUID UNPRICED = new UUID(0, 3);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Caller cashier = cashierOf(company);

    @BeforeEach
    void prepare() {
        inventory.reset();
        priceRepo.upsert(company, P1, new BigDecimal("3.50"));
        priceRepo.upsert(company, P2, new BigDecimal("10.00"));
    }

    private SaleResult sell(String key, String quantity) {
        return sales.create(cashier, company, key,
                new SaleRequest(branch, List.of(new SaleLineRequest(P1, new BigDecimal(quantity)))));
    }

    private static long count(List<Outcome<SaleResult>> outcomes, SaleStatus status) {
        return outcomes.stream().filter(o -> o.value().sale().status() == status).count();
    }

    @Test
    void laVentaGuardaElPrecioCopiadoYElTotalRedondeadoPorLinea() {
        inventory.setStock(company, branch, P1, "100");
        inventory.setStock(company, branch, P2, "100");

        // 0.505 x 3.50 = 1.7675 -> 1.77 (HALF_UP); 2 x 10.00 = 20.00; total 21.77
        SaleResult result = sales.create(cashier, company, "k1", new SaleRequest(branch, List.of(
                new SaleLineRequest(P1, new BigDecimal("0.505")),
                new SaleLineRequest(P2, new BigDecimal("2")))));

        assertThat(result.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        assertThat(result.sale().total()).isEqualByComparingTo("21.77");
        assertThat(result.sale().lines()).hasSize(2);
        assertThat(result.sale().lines().get(0).lineTotal()).isEqualByComparingTo("1.77");
        assertThat(result.sale().lines().get(1).lineTotal()).isEqualByComparingTo("20.00");

        // Cambiar el precio después no altera la venta ya hecha.
        priceRepo.upsert(company, P1, new BigDecimal("9.99"));
        SaleResponse later = sales.get(cashier, company, result.sale().id());
        assertThat(later.lines().get(0).unitPrice()).isEqualByComparingTo("3.50");
        assertThat(later.total()).isEqualByComparingTo("21.77");
    }

    @Test
    void unaVentaSinStockQuedaRechazadaConSuMotivoYNoDescuenta() {
        inventory.setStock(company, branch, P1, "1");

        SaleResult result = sell("k1", "2");

        assertThat(result.sale().status()).isEqualTo(SaleStatus.REJECTED);
        assertThat(result.sale().rejectionReason()).contains("Stock insuficiente");
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("1");
        assertThat(countSales(company)).isEqualTo(1);
    }

    @Test
    void siElPedidoSePierdeLaVentaQuedaPendienteYElReintentoLaConfirmaUnaSolaVez() {
        inventory.setStock(company, branch, P1, "10");
        inventory.injectFaults(Fault.LOST_REQUEST);

        SaleResult first = sell("k1", "2");

        assertThat(first.sale().status()).isEqualTo(SaleStatus.PENDING);
        assertThat(inventory.stockOf(company, branch, P1)).as("todavía no se descontó").isEqualByComparingTo("10");

        SaleResult confirmed = sales.confirm(cashier, company, first.sale().id());

        assertThat(confirmed.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("8");
        assertThat(inventory.appliedBatches()).isEqualTo(1);
    }

    @Test
    void siLaRespuestaSePierdeDespuesDeAplicarElReintentoNoDescuentaDosVeces() {
        inventory.setStock(company, branch, P1, "10");
        inventory.injectFaults(Fault.LOST_RESPONSE);

        SaleResult first = sell("k1", "2");

        // Inventario ya descontó, pero la venta no lo sabe: queda PENDING. Esta es la ventana de la decisión D8.
        assertThat(first.sale().status()).isEqualTo(SaleStatus.PENDING);
        assertThat(inventory.stockOf(company, branch, P1)).as("ya descontado").isEqualByComparingTo("8");

        SaleResult confirmed = sales.confirm(cashier, company, first.sale().id());

        assertThat(confirmed.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        assertThat(inventory.stockOf(company, branch, P1)).as("sigue descontado una sola vez").isEqualByComparingTo("8");
        assertThat(inventory.appliedBatches()).isEqualTo(1);
        assertThat(inventory.calls()).isEqualTo(2);
    }

    @Test
    void elReintentoConLaMismaClaveDelClienteNoCreaOtraVenta() {
        inventory.setStock(company, branch, P1, "10");

        SaleResult first = sell("k1", "2");
        SaleResult retry = sell("k1", "2");

        assertThat(first.created()).isTrue();
        assertThat(retry.created()).isFalse();
        assertThat(retry.sale().id()).isEqualTo(first.sale().id());
        assertThat(countSales(company)).isEqualTo(1);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("8");
    }

    @Test
    void cuarentaVentasSimultaneasDeLaUltimaUnidadTienenUnaSolaGanadora() throws Exception {
        inventory.setStock(company, branch, P1, "1");

        List<Callable<SaleResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String key = "venta-" + i;
            tasks.add(() -> sell(key, "1"));
        }
        List<Outcome<SaleResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(count(outcomes, SaleStatus.CONFIRMED)).as("confirmadas").isEqualTo(1);
        assertThat(count(outcomes, SaleStatus.REJECTED)).as("rechazadas").isEqualTo(39);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("0");
        assertThat(countSales(company)).as("todas quedan registradas").isEqualTo(40);
        assertThat(inventory.appliedBatches()).isEqualTo(1);
    }

    @Test
    void elMismoClienteReintentandoEnParaleloLaMismaVentaLaRegistraYLaDescuentaUnaVez() throws Exception {
        inventory.setStock(company, branch, P1, "10");

        List<Callable<SaleResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> sell("misma-venta", "1"));
        }
        List<Outcome<SaleResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().sale().status() == SaleStatus.CONFIRMED);
        assertThat(outcomes.stream().map(o -> o.value().sale().id()).distinct().count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).as("creaciones").isEqualTo(1);
        assertThat(countSales(company)).isEqualTo(1);
        assertThat(inventory.appliedBatches()).isEqualTo(1);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("9");
    }

    @Test
    void veinteConfirmacionesSimultaneasDeUnaVentaPendienteLaConfirmanUnaSolaVez() throws Exception {
        inventory.setStock(company, branch, P1, "10");
        inventory.injectFaults(Fault.LOST_REQUEST);
        SaleResult pending = sell("k1", "2");
        assertThat(pending.sale().status()).isEqualTo(SaleStatus.PENDING);
        UUID saleId = pending.sale().id();

        List<Callable<SaleResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> sales.confirm(cashier, company, saleId));
        }
        List<Outcome<SaleResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().sale().status() == SaleStatus.CONFIRMED);
        assertThat(inventory.appliedBatches()).isEqualTo(1);
        assertThat(inventory.stockOf(company, branch, P1)).isEqualByComparingTo("8");
    }

    @Test
    void unProductoSinPrecioNoCreaLaVentaNiTocaInventario() {
        assertThatThrownBy(() -> sales.create(cashier, company, "k1",
                new SaleRequest(branch, List.of(new SaleLineRequest(UNPRICED, BigDecimal.ONE)))))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(countSales(company)).isZero();
        assertThat(inventory.calls()).isZero();
    }
}