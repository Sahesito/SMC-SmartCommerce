package com.smartcommerce.sales.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Pide a inventory-service la salida o la devolución múltiple atómica de las líneas de una venta. */
public interface InventoryClient {

    IssueOutcome issue(UUID companyId, UUID branchId, String batchKey, String reason, List<InventoryLine> lines);

    IssueOutcome returnStock(UUID companyId, UUID branchId, String batchKey, String reason,
                             List<InventoryLine> lines);

    record InventoryLine(UUID productId, BigDecimal quantity) {
    }

    enum Result {
        /** Inventario aplicó (o ya había aplicado) la operación. */
        APPLIED,
        /** Inventario la rechazó de forma definitiva (por ejemplo, stock insuficiente). */
        REJECTED,
        /** No se sabe qué pasó (caída, tiempo agotado, error 5xx): hay que reintentar. */
        UNAVAILABLE
    }

    record IssueOutcome(Result result, String reason) {

        public static IssueOutcome applied() {
            return new IssueOutcome(Result.APPLIED, null);
        }

        public static IssueOutcome rejected(String reason) {
            return new IssueOutcome(Result.REJECTED, reason);
        }

        public static IssueOutcome unavailable() {
            return new IssueOutcome(Result.UNAVAILABLE, null);
        }
    }
}