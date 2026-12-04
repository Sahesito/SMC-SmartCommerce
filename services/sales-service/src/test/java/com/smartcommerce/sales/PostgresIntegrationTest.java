package com.smartcommerce.sales;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.sales.inventory.FakeInventoryClient;
import com.smartcommerce.sales.price.PriceRepository;
import com.smartcommerce.sales.sale.SaleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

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

/** Aplicación completa con PostgreSQL 17 real, seguridad real (JWKS falso) e inventario simulado. */
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.cloud.service-registry.auto-registration.enabled=false",
        "smartcommerce.remote.mode=fake"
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
        String urlWithSchema = url + (url.contains("?") ? "&" : "?") + "currentSchema=sales";
        registry.add("spring.datasource.url", () -> urlWithSchema);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("smartcommerce.jwt.jwk-set-uri", TestJwt::jwksUri);
    }

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected SaleService sales;
    @Autowired
    protected PriceRepository priceRepo;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected FakeInventoryClient inventory;

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected static Caller cashierOf(UUID companyId) {
        return new Caller(UUID.randomUUID(), companyId, false, Set.of("CASHIER"));
    }

    protected long countSales(UUID company) {
        return jdbc.sql("SELECT count(*) FROM sales WHERE company_id = :c")
                .param("c", company).query(Long.class).single();
    }

    protected static String idOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    protected record Outcome<T>(T value, Exception error) {

        boolean ok() {
            return error == null;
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