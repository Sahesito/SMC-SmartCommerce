package com.smartcommerce.inventory;

import com.smartcommerce.inventory.stock.InventoryService;
import com.smartcommerce.inventory.stock.MovementRequest;
import com.smartcommerce.inventory.stock.MovementType;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Aplicación completa, seguridad real (JWKS falso) y un único PostgreSQL 17 compartido por las clases. */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.cloud.service-registry.auto-registration.enabled=false",
        "smartcommerce.references.mode=fake"
})
@AutoConfigureMockMvc
abstract class PostgresIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = POSTGRES.getJdbcUrl();
        String urlWithSchema = url + (url.contains("?") ? "&" : "?") + "currentSchema=inventory";
        registry.add("spring.datasource.url", () -> urlWithSchema);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("smartcommerce.jwt.jwk-set-uri", TestJwt::jwksUri);
    }

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected InventoryService inventory;
    @Autowired
    protected JdbcClient jdbc;

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected static Caller keeperOf(UUID companyId) {
        return new Caller(UUID.randomUUID(), companyId, false, Set.of("WAREHOUSE_KEEPER"));
    }

    protected static MovementRequest request(UUID branch, UUID product, MovementType type, String quantity) {
        return new MovementRequest(branch, product, type, new BigDecimal(quantity), null);
    }

    protected record Ledger(long movements, BigDecimal netDelta, BigDecimal lowestBalance) {
    }

    protected Ledger ledger(UUID company, UUID branch, UUID product) {
        return jdbc.sql("SELECT count(*) AS n, coalesce(sum(quantity_delta), 0) AS net, "
                        + "coalesce(min(resulting_quantity), 0) AS lowest FROM stock_movements "
                        + "WHERE company_id = :c AND branch_id = :b AND product_id = :p")
                .param("c", company).param("b", branch).param("p", product)
                .query((rs, i) -> new Ledger(rs.getLong("n"), rs.getBigDecimal("net"), rs.getBigDecimal("lowest")))
                .single();
    }

    protected BigDecimal stockOf(UUID company, UUID branch, UUID product) {
        return jdbc.sql("SELECT quantity FROM stock_levels "
                        + "WHERE company_id = :c AND branch_id = :b AND product_id = :p")
                .param("c", company).param("b", branch).param("p", product)
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    protected record Outcome<T>(T value, Exception error) {

        boolean ok() {
            return error == null;
        }

        boolean conflict() {
            return error instanceof ApiException api && api.getStatus() == HttpStatus.CONFLICT;
        }
    }

    /** Lanza todas las tareas a la vez (compuerta común) y recoge el resultado o el error de cada una. */
    protected static <T> List<Outcome<T>> runConcurrently(int threads, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Outcome<T>>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit((Callable<Outcome<T>>) () -> {
                    start.await();
                    try {
                        return new Outcome<>(task.call(), null);
                    } catch (Exception e) {
                        return new Outcome<>(null, e);
                    }
                }));
            }
            start.countDown();
            List<Outcome<T>> results = new ArrayList<>();
            for (Future<Outcome<T>> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}