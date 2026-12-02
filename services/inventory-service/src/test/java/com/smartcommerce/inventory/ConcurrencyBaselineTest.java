package com.smartcommerce.inventory;

import com.smartcommerce.inventory.stock.MovementResult;
import com.smartcommerce.inventory.stock.MovementType;
import com.smartcommerce.platform.security.Caller;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyBaselineTest extends PostgresIntegrationTest {

    private static final int INITIAL_STOCK = 100;
    private static final int OPERATIONS = 200;
    private static final int THREADS = 32;

    @Test
    void comparaUnaImplementacionIngenuaConLaAtomicaBajoLaMismaCarga() throws Exception {
        // ---- Línea base: leer, restar en memoria y escribir, sin bloqueo ni condición en el UPDATE ----
        UUID company = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        jdbc.sql("INSERT INTO stock_levels (company_id, branch_id, product_id, quantity) VALUES (:c, :b, :p, :q)")
                .param("c", company).param("b", branch).param("p", product).param("q", INITIAL_STOCK).update();

        List<Callable<Boolean>> naiveTasks = new ArrayList<>();
        for (int i = 0; i < OPERATIONS; i++) {
            naiveTasks.add(() -> naiveIssue(company, branch, product));
        }
        List<Outcome<Boolean>> naive = runConcurrently(THREADS, naiveTasks);
        long naiveAccepted = naive.stream().filter(o -> o.ok() && o.value()).count();
        BigDecimal naiveFinal = stockOf(company, branch, product);
        long naiveDeducted = INITIAL_STOCK - naiveFinal.longValue();

        // ---- Implementación atómica: la misma carga ----
        UUID company2 = UUID.randomUUID();
        Caller keeper = keeperOf(company2);
        inventory.record(keeper, company2, "seed", request(branch, product, MovementType.RECEIPT, "" + INITIAL_STOCK));
        List<Callable<MovementResult>> atomicTasks = new ArrayList<>();
        for (int i = 0; i < OPERATIONS; i++) {
            String key = "issue-" + i;
            atomicTasks.add(() -> inventory.record(keeper, company2, key, request(branch, product, MovementType.ISSUE, "1")));
        }
        List<Outcome<MovementResult>> atomic = runConcurrently(THREADS, atomicTasks);
        long atomicAccepted = atomic.stream().filter(o -> o.ok() && o.value().created()).count();
        BigDecimal atomicFinal = stockOf(company2, branch, product);
        long atomicDeducted = INITIAL_STOCK - atomicFinal.longValue();

        System.out.printf("%n=== LÍNEA BASE DE CONCURRENCIA (stock inicial %d, %d salidas de 1 unidad, %d hilos) ===%n",
                INITIAL_STOCK, OPERATIONS, THREADS);
        System.out.printf("Ingenua : aceptó %d salidas, descontó %d unidades, saldo final %s -> %d actualizaciones perdidas%n",
                naiveAccepted, naiveDeducted, naiveFinal.toPlainString(), naiveAccepted - naiveDeducted);
        System.out.printf("Atómica : aceptó %d salidas, descontó %d unidades, saldo final %s -> %d actualizaciones perdidas%n%n",
                atomicAccepted, atomicDeducted, atomicFinal.toPlainString(), atomicAccepted - atomicDeducted);

        // Solo se afirma la implementación real; la ingenua se reporta.
        assertThat(atomicAccepted).isEqualTo(INITIAL_STOCK);
        assertThat(atomicDeducted).isEqualTo(INITIAL_STOCK);
        assertThat(atomicFinal).isEqualByComparingTo("0");
    }

    /** Implementación incorrecta a propósito, solo para medir la línea base. */
    private boolean naiveIssue(UUID company, UUID branch, UUID product) throws InterruptedException {
        BigDecimal current = jdbc.sql("SELECT quantity FROM stock_levels "
                        + "WHERE company_id = :c AND branch_id = :b AND product_id = :p")
                .param("c", company).param("b", branch).param("p", product)
                .query(BigDecimal.class).single();
        if (current.compareTo(BigDecimal.ONE) < 0) {
            return false;
        }
        Thread.sleep(2); // ventana entre leer y escribir, como la que deja cualquier lógica de negocio real
        jdbc.sql("UPDATE stock_levels SET quantity = :q WHERE company_id = :c AND branch_id = :b AND product_id = :p")
                .param("q", current.subtract(BigDecimal.ONE))
                .param("c", company).param("b", branch).param("p", product).update();
        return true;
    }
}