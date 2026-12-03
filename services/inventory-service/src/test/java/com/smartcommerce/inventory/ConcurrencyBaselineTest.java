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

/**
 * Compara una implementación ingenua (leer, restar, escribir) con la atómica bajo la misma carga.
 * Rondas configurables: -Dconcurrency.rounds=20 (por defecto 1).
 * Solo se afirma la implementación real; la ingenua se mide y se reporta.
 */
class ConcurrencyBaselineTest extends PostgresIntegrationTest {

    private static final int INITIAL_STOCK = 100;
    private static final int OPERATIONS = 200;
    private static final int THREADS = 32;

    @Test
    void comparaUnaImplementacionIngenuaConLaAtomicaBajoLaMismaCarga() throws Exception {
        int rounds = Integer.getInteger("concurrency.rounds", 1);
        System.out.printf("%nCONFIG;stock_inicial=%d;operaciones=%d;hilos=%d;rondas=%d%n",
                INITIAL_STOCK, OPERATIONS, THREADS, rounds);
        for (int round = 1; round <= rounds; round++) {
            measureNaive();
            measureAtomic();
        }
    }

    private void measureNaive() throws Exception {
        UUID company = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        jdbc.sql("INSERT INTO stock_levels (company_id, branch_id, product_id, quantity) VALUES (:c, :b, :p, :q)")
                .param("c", company).param("b", branch).param("p", product).param("q", INITIAL_STOCK).update();

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < OPERATIONS; i++) {
            tasks.add(() -> naiveIssue(company, branch, product));
        }
        List<Outcome<Boolean>> outcomes = runConcurrently(THREADS, tasks);

        long accepted = outcomes.stream().filter(o -> o.ok() && o.value()).count();
        BigDecimal finalStock = stockOf(company, branch, product);
        long deducted = INITIAL_STOCK - finalStock.longValue();
        System.out.printf("RESULTADO;ingenua;%d;%d;%s;%d%n",
                accepted, deducted, finalStock.toPlainString(), accepted - deducted);
    }

    private void measureAtomic() throws Exception {
        UUID company = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        Caller keeper = keeperOf(company);
        inventory.record(keeper, company, "seed", request(branch, product, MovementType.RECEIPT, "" + INITIAL_STOCK));

        List<Callable<MovementResult>> tasks = new ArrayList<>();
        for (int i = 0; i < OPERATIONS; i++) {
            String key = "issue-" + i;
            tasks.add(() -> inventory.record(keeper, company, key, request(branch, product, MovementType.ISSUE, "1")));
        }
        List<Outcome<MovementResult>> outcomes = runConcurrently(THREADS, tasks);

        long accepted = outcomes.stream().filter(o -> o.ok() && o.value().created()).count();
        BigDecimal finalStock = stockOf(company, branch, product);
        long deducted = INITIAL_STOCK - finalStock.longValue();
        System.out.printf("RESULTADO;atomica;%d;%d;%s;%d%n",
                accepted, deducted, finalStock.toPlainString(), accepted - deducted);

        assertThat(accepted).isEqualTo(INITIAL_STOCK);
        assertThat(deducted).isEqualTo(INITIAL_STOCK);
        assertThat(finalStock).isEqualByComparingTo("0");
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
        long pauseMs = Long.getLong("concurrency.naive.pause.ms", 2L);
        if (pauseMs > 0) {
            Thread.sleep(pauseMs);
        }
        jdbc.sql("UPDATE stock_levels SET quantity = :q WHERE company_id = :c AND branch_id = :b AND product_id = :p")
                .param("q", current.subtract(BigDecimal.ONE))
                .param("c", company).param("b", branch).param("p", product).update();
        return true;
    }
}