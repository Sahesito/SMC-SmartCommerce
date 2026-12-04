package com.smartcommerce.sales.price;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
public class PriceRepository {

    public record PriceRow(UUID productId, BigDecimal unitPrice, OffsetDateTime updatedAt) {
    }

    private static final RowMapper<PriceRow> PRICE_MAPPER = (rs, rowNum) -> new PriceRow(
            rs.getObject("product_id", UUID.class),
            rs.getBigDecimal("unit_price"),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public PriceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PriceRow upsert(UUID companyId, UUID productId, BigDecimal unitPrice) {
        return jdbc.sql("INSERT INTO product_prices (company_id, product_id, unit_price) "
                        + "VALUES (:company, :product, :price) "
                        + "ON CONFLICT (company_id, product_id) "
                        + "DO UPDATE SET unit_price = EXCLUDED.unit_price, updated_at = now() "
                        + "RETURNING product_id, unit_price, updated_at")
                .param("company", companyId)
                .param("product", productId)
                .param("price", unitPrice)
                .query(PRICE_MAPPER)
                .single();
    }

    public Map<UUID, BigDecimal> findPrices(UUID companyId, Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return Map.of();
        }
        List<PriceRow> rows = jdbc.sql("SELECT product_id, unit_price, updated_at FROM product_prices "
                        + "WHERE company_id = :company AND product_id IN (:products)")
                .param("company", companyId)
                .param("products", productIds)
                .query(PRICE_MAPPER)
                .list();
        return rows.stream().collect(Collectors.toMap(PriceRow::productId, PriceRow::unitPrice));
    }

    public List<PriceRow> findAll(UUID companyId) {
        return jdbc.sql("SELECT product_id, unit_price, updated_at FROM product_prices "
                        + "WHERE company_id = :company ORDER BY product_id")
                .param("company", companyId)
                .query(PRICE_MAPPER)
                .list();
    }
}