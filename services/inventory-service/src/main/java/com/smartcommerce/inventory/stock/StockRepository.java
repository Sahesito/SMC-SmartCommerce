package com.smartcommerce.inventory.stock;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Todo el acceso a datos del inventario, en SQL explícito. */
@Repository
public class StockRepository {

    public record MovementRow(UUID id, UUID companyId, UUID branchId, UUID productId, String type,
                              BigDecimal quantityDelta, BigDecimal resultingQuantity, String reason,
                              String idempotencyKey, UUID createdBy, OffsetDateTime createdAt) {
    }

    public record StockRow(UUID productId, BigDecimal quantity, OffsetDateTime updatedAt) {
    }

    private static final String MOVEMENT_COLUMNS =
            "id, company_id, branch_id, product_id, type, quantity_delta, resulting_quantity, "
                    + "reason, idempotency_key, created_by, created_at";

    private static final RowMapper<MovementRow> MOVEMENT_MAPPER = (rs, rowNum) -> new MovementRow(
            rs.getObject("id", UUID.class),
            rs.getObject("company_id", UUID.class),
            rs.getObject("branch_id", UUID.class),
            rs.getObject("product_id", UUID.class),
            rs.getString("type"),
            rs.getBigDecimal("quantity_delta"),
            rs.getBigDecimal("resulting_quantity"),
            rs.getString("reason"),
            rs.getString("idempotency_key"),
            rs.getObject("created_by", UUID.class),
            rs.getObject("created_at", OffsetDateTime.class));

    private static final RowMapper<StockRow> STOCK_MAPPER = (rs, rowNum) -> new StockRow(
            rs.getObject("product_id", UUID.class),
            rs.getBigDecimal("quantity"),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public StockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Suma stock en una sola sentencia atómica (crea la fila si no existe). Devuelve el saldo resultante. */
    public BigDecimal increase(UUID companyId, UUID branchId, UUID productId, BigDecimal amount) {
        return jdbc.sql("INSERT INTO stock_levels (company_id, branch_id, product_id, quantity) "
                        + "VALUES (:company, :branch, :product, :amount) "
                        + "ON CONFLICT (company_id, branch_id, product_id) "
                        + "DO UPDATE SET quantity = stock_levels.quantity + EXCLUDED.quantity, updated_at = now() "
                        + "RETURNING quantity")
                .param("company", companyId)
                .param("branch", branchId)
                .param("product", productId)
                .param("amount", amount)
                .query(BigDecimal.class)
                .single();
    }

    /** Resta stock solo si alcanza, en una sola sentencia atómica. Vacío significa stock insuficiente. */
    public Optional<BigDecimal> decrease(UUID companyId, UUID branchId, UUID productId, BigDecimal amount) {
        return jdbc.sql("UPDATE stock_levels SET quantity = quantity - :amount, updated_at = now() "
                        + "WHERE company_id = :company AND branch_id = :branch AND product_id = :product "
                        + "AND quantity >= :amount "
                        + "RETURNING quantity")
                .param("company", companyId)
                .param("branch", branchId)
                .param("product", productId)
                .param("amount", amount)
                .query(BigDecimal.class)
                .optional();
    }

    public MovementRow insertMovement(UUID companyId, UUID branchId, UUID productId, String type,
                                      BigDecimal delta, BigDecimal resulting, String reason,
                                      String idempotencyKey, UUID createdBy) {
        return jdbc.sql("INSERT INTO stock_movements (company_id, branch_id, product_id, type, quantity_delta, "
                        + "resulting_quantity, reason, idempotency_key, created_by) "
                        + "VALUES (:company, :branch, :product, :type, :delta, :resulting, :reason, :key, :by) "
                        + "RETURNING " + MOVEMENT_COLUMNS)
                .param("company", companyId)
                .param("branch", branchId)
                .param("product", productId)
                .param("type", type)
                .param("delta", delta)
                .param("resulting", resulting)
                .param("reason", reason)
                .param("key", idempotencyKey)
                .param("by", createdBy)
                .query(MOVEMENT_MAPPER)
                .single();
    }

    public Optional<MovementRow> findByIdempotencyKey(UUID companyId, String idempotencyKey) {
        return jdbc.sql("SELECT " + MOVEMENT_COLUMNS + " FROM stock_movements "
                        + "WHERE company_id = :company AND idempotency_key = :key")
                .param("company", companyId)
                .param("key", idempotencyKey)
                .query(MOVEMENT_MAPPER)
                .optional();
    }

    public List<MovementRow> findHistory(UUID companyId, UUID branchId, UUID productId, int limit, int offset) {
        return jdbc.sql("SELECT " + MOVEMENT_COLUMNS + " FROM stock_movements "
                        + "WHERE company_id = :company AND branch_id = :branch AND product_id = :product "
                        + "ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("company", companyId)
                .param("branch", branchId)
                .param("product", productId)
                .param("limit", limit)
                .param("offset", offset)
                .query(MOVEMENT_MAPPER)
                .list();
    }

    public List<StockRow> findStock(UUID companyId, UUID branchId) {
        return jdbc.sql("SELECT product_id, quantity, updated_at FROM stock_levels "
                        + "WHERE company_id = :company AND branch_id = :branch ORDER BY product_id")
                .param("company", companyId)
                .param("branch", branchId)
                .query(STOCK_MAPPER)
                .list();
    }

    public MovementRow insertMovementInBatch(UUID companyId, UUID branchId, UUID productId, String type,
                                             BigDecimal delta, BigDecimal resulting, String reason,
                                             String idempotencyKey, UUID createdBy, String batchKey) {
        return jdbc.sql("INSERT INTO stock_movements (company_id, branch_id, product_id, type, quantity_delta, "
                        + "resulting_quantity, reason, idempotency_key, created_by, batch_key) "
                        + "VALUES (:company, :branch, :product, :type, :delta, :resulting, :reason, :key, :by, :batch) "
                        + "RETURNING " + MOVEMENT_COLUMNS)
                .param("company", companyId)
                .param("branch", branchId)
                .param("product", productId)
                .param("type", type)
                .param("delta", delta)
                .param("resulting", resulting)
                .param("reason", reason)
                .param("key", idempotencyKey)
                .param("by", createdBy)
                .param("batch", batchKey)
                .query(MOVEMENT_MAPPER)
                .single();
    }

    public List<MovementRow> findByBatchKey(UUID companyId, String batchKey) {
        return jdbc.sql("SELECT " + MOVEMENT_COLUMNS + " FROM stock_movements "
                        + "WHERE company_id = :company AND batch_key = :batch ORDER BY product_id")
                .param("company", companyId)
                .param("batch", batchKey)
                .query(MOVEMENT_MAPPER)
                .list();
    }
}