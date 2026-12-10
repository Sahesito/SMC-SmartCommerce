package com.smartcommerce.sales.sale;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SaleRepository {

    public record SaleRow(UUID id, UUID companyId, UUID branchId, String status, BigDecimal total,
                          String clientKey, String rejectionReason, UUID createdBy, OffsetDateTime createdAt) {
    }

    public record LineRow(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    private static final String SALE_COLUMNS =
            "id, company_id, branch_id, status, total, client_key, rejection_reason, created_by, created_at";

    private static final RowMapper<SaleRow> SALE_MAPPER = (rs, rowNum) -> new SaleRow(
            rs.getObject("id", UUID.class),
            rs.getObject("company_id", UUID.class),
            rs.getObject("branch_id", UUID.class),
            rs.getString("status"),
            rs.getBigDecimal("total"),
            rs.getString("client_key"),
            rs.getString("rejection_reason"),
            rs.getObject("created_by", UUID.class),
            rs.getObject("created_at", OffsetDateTime.class));

    private static final RowMapper<LineRow> LINE_MAPPER = (rs, rowNum) -> new LineRow(
            rs.getObject("product_id", UUID.class),
            rs.getBigDecimal("quantity"),
            rs.getBigDecimal("unit_price"),
            rs.getBigDecimal("line_total"));

    private final JdbcClient jdbc;

    public SaleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public SaleRow insertSale(UUID companyId, UUID branchId, BigDecimal total, String clientKey, UUID createdBy) {
        return jdbc.sql("INSERT INTO sales (company_id, branch_id, status, total, client_key, created_by) "
                        + "VALUES (:company, :branch, 'PENDING', :total, :key, :by) RETURNING " + SALE_COLUMNS)
                .param("company", companyId)
                .param("branch", branchId)
                .param("total", total)
                .param("key", clientKey)
                .param("by", createdBy)
                .query(SALE_MAPPER)
                .single();
    }

    public void insertLine(UUID saleId, UUID productId, BigDecimal quantity, BigDecimal unitPrice,
                           BigDecimal lineTotal) {
        jdbc.sql("INSERT INTO sale_lines (sale_id, product_id, quantity, unit_price, line_total) "
                        + "VALUES (:sale, :product, :quantity, :price, :total)")
                .param("sale", saleId)
                .param("product", productId)
                .param("quantity", quantity)
                .param("price", unitPrice)
                .param("total", lineTotal)
                .update();
    }

    public Optional<SaleRow> findById(UUID companyId, UUID saleId) {
        return jdbc.sql("SELECT " + SALE_COLUMNS + " FROM sales WHERE company_id = :company AND id = :id")
                .param("company", companyId)
                .param("id", saleId)
                .query(SALE_MAPPER)
                .optional();
    }

    public Optional<SaleRow> findByClientKey(UUID companyId, String clientKey) {
        return jdbc.sql("SELECT " + SALE_COLUMNS + " FROM sales WHERE company_id = :company AND client_key = :key")
                .param("company", companyId)
                .param("key", clientKey)
                .query(SALE_MAPPER)
                .optional();
    }

    public List<LineRow> findLines(UUID saleId) {
        return jdbc.sql("SELECT product_id, quantity, unit_price, line_total FROM sale_lines "
                        + "WHERE sale_id = :sale ORDER BY product_id")
                .param("sale", saleId)
                .query(LINE_MAPPER)
                .list();
    }

    public List<SaleRow> findRecent(UUID companyId, int limit, int offset) {
        return jdbc.sql("SELECT " + SALE_COLUMNS + " FROM sales WHERE company_id = :company "
                        + "ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("company", companyId)
                .param("limit", limit)
                .param("offset", offset)
                .query(SALE_MAPPER)
                .list();
    }

    /** Solo cambia una venta pendiente: dos confirmaciones simultáneas no se pisan. */
    public int markConfirmed(UUID companyId, UUID saleId) {
        return jdbc.sql("UPDATE sales SET status = 'CONFIRMED', updated_at = now() "
                        + "WHERE company_id = :company AND id = :id AND status = 'PENDING'")
                .param("company", companyId)
                .param("id", saleId)
                .update();
    }

    public int markRejected(UUID companyId, UUID saleId, String reason) {
        return jdbc.sql("UPDATE sales SET status = 'REJECTED', rejection_reason = :reason, updated_at = now() "
                        + "WHERE company_id = :company AND id = :id AND status = 'PENDING'")
                .param("company", companyId)
                .param("id", saleId)
                .param("reason", reason)
                .update();
    }

    /** Solo pasa a VOID_PENDING una venta confirmada; si otra petición ya lo hizo, no cambia nada. */
    public int markVoidPending(UUID companyId, UUID saleId, String reason, UUID voidedBy) {
        return jdbc.sql("UPDATE sales SET status = 'VOID_PENDING', void_reason = :reason, voided_by = :by, "
                        + "updated_at = now() WHERE company_id = :company AND id = :id AND status = 'CONFIRMED'")
                .param("company", companyId)
                .param("id", saleId)
                .param("reason", reason)
                .param("by", voidedBy)
                .update();
    }

    public int markVoided(UUID companyId, UUID saleId) {
        return jdbc.sql("UPDATE sales SET status = 'VOIDED', voided_at = now(), updated_at = now() "
                        + "WHERE company_id = :company AND id = :id AND status = 'VOID_PENDING'")
                .param("company", companyId)
                .param("id", saleId)
                .update();
    }

    /** Si inventario rechaza la devolución de forma definitiva, la venta vuelve a estar confirmada. */
    public int revertVoid(UUID companyId, UUID saleId) {
        return jdbc.sql("UPDATE sales SET status = 'CONFIRMED', void_reason = NULL, voided_by = NULL, "
                        + "updated_at = now() WHERE company_id = :company AND id = :id AND status = 'VOID_PENDING'")
                .param("company", companyId)
                .param("id", saleId)
                .update();
    }
}