package com.smartcommerce.sales.inventory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Inventario simulado: aplica todas las líneas o ninguna (todo bajo un mismo cerrojo, como la transacción
 * real), es idempotente por clave de lote y permite inyectar fallos.
 */
@Component
@ConditionalOnProperty(name = "smartcommerce.remote.mode", havingValue = "fake")
public class FakeInventoryClient implements InventoryClient {

    public enum Fault {
        /** El pedido se pierde antes de llegar: inventario no aplica nada. */
        LOST_REQUEST,
        /** Inventario aplica la salida pero la respuesta se pierde: quien llama no sabe qué pasó. */
        LOST_RESPONSE
    }

    private final Map<String, BigDecimal> stock = new HashMap<>();
    private final Set<String> appliedBatches = new HashSet<>();
    private final Deque<Fault> faults = new ArrayDeque<>();
    private int calls;

    public synchronized void reset() {
        stock.clear();
        appliedBatches.clear();
        faults.clear();
        calls = 0;
    }

    public synchronized void setStock(UUID companyId, UUID branchId, UUID productId, String quantity) {
        stock.put(key(companyId, branchId, productId), new BigDecimal(quantity));
    }

    public synchronized BigDecimal stockOf(UUID companyId, UUID branchId, UUID productId) {
        return stock.getOrDefault(key(companyId, branchId, productId), BigDecimal.ZERO);
    }

    /** Los fallos se consumen en orden, uno por llamada. */
    public synchronized void injectFaults(Fault... newFaults) {
        faults.addAll(List.of(newFaults));
    }

    public synchronized int calls() {
        return calls;
    }

    public synchronized int appliedBatches() {
        return appliedBatches.size();
    }

    @Override
    public synchronized IssueOutcome issue(UUID companyId, UUID branchId, String batchKey, String reason,
                                           List<InventoryLine> lines) {
        calls++;
        Fault fault = faults.poll();
        if (fault == Fault.LOST_REQUEST) {
            return IssueOutcome.unavailable();
        }
        IssueOutcome outcome = apply(companyId, branchId, batchKey, lines);
        return fault == Fault.LOST_RESPONSE ? IssueOutcome.unavailable() : outcome;
    }

    private IssueOutcome apply(UUID companyId, UUID branchId, String batchKey, List<InventoryLine> lines) {
        String batch = companyId + "|" + batchKey;
        if (appliedBatches.contains(batch)) {
            return IssueOutcome.applied(); // reintento: ya estaba aplicado
        }
        for (InventoryLine line : lines) {
            if (stockOf(companyId, branchId, line.productId()).compareTo(line.quantity()) < 0) {
                return IssueOutcome.rejected("Stock insuficiente para el producto " + line.productId());
            }
        }
        for (InventoryLine line : lines) {
            stock.merge(key(companyId, branchId, line.productId()), line.quantity().negate(), BigDecimal::add);
        }
        appliedBatches.add(batch);
        return IssueOutcome.applied();
    }

    private static String key(UUID companyId, UUID branchId, UUID productId) {
        return companyId + "|" + branchId + "|" + productId;
    }
}