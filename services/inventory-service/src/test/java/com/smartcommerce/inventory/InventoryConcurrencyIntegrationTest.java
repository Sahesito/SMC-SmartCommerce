package com.smartcommerce.inventory;

import com.smartcommerce.inventory.stock.MovementResult;
import com.smartcommerce.inventory.stock.MovementType;
import com.smartcommerce.platform.security.Caller;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryConcurrencyIntegrationTest extends PostgresIntegrationTest {

    private static final int THREADS = 32;

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final Caller keeper = keeperOf(company);

    @Test
    void lasSalidasConcurrentesNuncaVendenMasDeLoQueHay() throws Exception {
        inventory.record(keeper, company, "seed", request(branch, product, MovementType.RECEIPT, "50"));

        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            String key = "issue-" + i;
            tasks.add(() -> inventory.record(keeper, company, key, request(branch, product, MovementType.ISSUE, "1")));
        }
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        long applied = outcomes.stream().filter(o -> o.ok() && o.value().created()).count();
        long rejected = outcomes.stream().filter(Outcome::conflict).count();
        assertThat(applied).as("salidas aplicadas").isEqualTo(50);
        assertThat(rejected).as("salidas rechazadas por stock insuficiente").isEqualTo(150);
        assertThat(applied + rejected).as("ninguna otra falla").isEqualTo(200);

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("0");
        Ledger ledger = ledger(company, branch, product);
        assertThat(ledger.movements()).as("1 entrada + 50 salidas").isEqualTo(51);
        assertThat(ledger.netDelta()).isEqualByComparingTo("0");
        assertThat(ledger.lowestBalance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
    }

    @Test
    void entradasYSalidasConcurrentesDejanElSaldoYElLibroConsistentes() throws Exception {
        inventory.record(keeper, company, "seed", request(branch, product, MovementType.RECEIPT, "1000"));

        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String receiptKey = "receipt-" + i;
            String issueKey = "issue-" + i;
            tasks.add(() -> inventory.record(keeper, company, receiptKey, request(branch, product, MovementType.RECEIPT, "2")));
            tasks.add(() -> inventory.record(keeper, company, issueKey, request(branch, product, MovementType.ISSUE, "1")));
        }
        Collections.shuffle(tasks);
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes).allMatch(o -> o.value().created());
        // 1000 + 300 entradas de 2 - 300 salidas de 1
        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("1300");
        Ledger ledger = ledger(company, branch, product);
        assertThat(ledger.movements()).isEqualTo(601);
        assertThat(ledger.netDelta()).isEqualByComparingTo("1300");
        assertThat(ledger.lowestBalance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
    }

    @Test
    void laMismaClaveEnParaleloSeAplicaUnaSolaVez() throws Exception {
        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> inventory.record(keeper, company, "clave-unica",
                    request(branch, product, MovementType.RECEIPT, "10")));
        }
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).as("aplicadas").isEqualTo(1);
        Set<UUID> movementIds = outcomes.stream().map(o -> o.value().movement().id()).collect(Collectors.toSet());
        assertThat(movementIds).as("todas devuelven el mismo movimiento").hasSize(1);
        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("10");
        assertThat(ledger(company, branch, product).movements()).isEqualTo(1);
    }

    @Test
    void reintentosConcurrentesDeMuchasOperacionesNoDuplicanMovimientos() throws Exception {
        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int operation = 0; operation < 100; operation++) {
            String key = "op-" + operation;
            for (int attempt = 0; attempt < 3; attempt++) {
                tasks.add(() -> inventory.record(keeper, company, key, request(branch, product, MovementType.RECEIPT, "1")));
            }
        }
        Collections.shuffle(tasks);
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).hasSize(300).allMatch(Outcome::ok);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).as("operaciones aplicadas").isEqualTo(100);
        assertThat(outcomes.stream().map(o -> o.value().movement().id()).distinct().count()).isEqualTo(100);
        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("100");
        assertThat(ledger(company, branch, product).movements()).isEqualTo(100);
    }

    @Test
    void elLibroDeMovimientosNoAdmiteModificaciones() {
        inventory.record(keeper, company, "k", request(branch, product, MovementType.RECEIPT, "5"));

        assertThatThrownBy(() -> jdbc.sql("UPDATE stock_movements SET reason = 'manipulado' WHERE company_id = :c")
                .param("c", company).update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("solo agregado");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM stock_movements WHERE company_id = :c")
                .param("c", company).update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("solo agregado");

        assertThat(ledger(company, branch, product).movements()).isEqualTo(1);
    }

    @Test
    void laBaseDeDatosImpideSaldosNegativosYMovimientosIncoherentes() {
        inventory.record(keeper, company, "k", request(branch, product, MovementType.RECEIPT, "5"));

        assertThatThrownBy(() -> jdbc.sql("UPDATE stock_levels SET quantity = -1 WHERE company_id = :c")
                .param("c", company).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        // Una salida con delta positivo contradice el tipo del movimiento.
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO stock_movements (company_id, branch_id, product_id, type, "
                        + "quantity_delta, resulting_quantity, idempotency_key, created_by) "
                        + "VALUES (:c, :b, :p, 'ISSUE', 5, 5, 'incoherente', :u)")
                .param("c", company).param("b", branch).param("p", product).param("u", UUID.randomUUID()).update())
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("5");
    }

    @Test
    void lamismaClaveDeSalidaEnParaleloConStockJustoSeAplicaUnaSolaVez() throws Exception {
        inventory.record(keeper, company, "seed", request(branch, product, MovementType.RECEIPT, "10"));

        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> inventory.record(keeper, company, "venta-unica",
                    request(branch, product, MovementType.ISSUE, "10")));
        }
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        assertThat(outcomes).allMatch(Outcome::ok);
        assertThat(outcomes.stream().filter(o -> o.value().created()).count()).as("aplicadas").isEqualTo(1);
        assertThat(outcomes.stream().map(o -> o.value().movement().id()).distinct().count()).isEqualTo(1);
        assertThat(stockOf(company, branch, product)).isEqualByComparingTo("0");
        assertThat(ledger(company, branch, product).movements()).isEqualTo(2);
    }
}