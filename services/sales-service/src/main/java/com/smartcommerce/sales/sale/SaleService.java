package com.smartcommerce.sales.sale;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import com.smartcommerce.sales.inventory.InventoryClient;
import com.smartcommerce.sales.inventory.InventoryClient.InventoryLine;
import com.smartcommerce.sales.inventory.InventoryClient.IssueOutcome;
import com.smartcommerce.sales.price.PriceRepository;
import com.smartcommerce.sales.reference.ReferenceChecker;
import com.smartcommerce.sales.sale.SaleRepository.LineRow;
import com.smartcommerce.sales.sale.SaleRepository.SaleRow;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@Service
public class SaleService {

    private static final Set<String> SELLER_ROLES = Set.of("CASHIER", "STORE_MANAGER", "COMPANY_ADMIN");
    private static final Set<String> READER_ROLES = Set.of("CASHIER", "STORE_MANAGER", "COMPANY_ADMIN",
            "OPERATIONS_MANAGER", "SUPERVISOR", "AUDITOR");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999.999");
    private static final int MAX_KEY_LENGTH = 100;
    private static final Set<String> VOIDER_ROLES = Set.of("STORE_MANAGER", "COMPANY_ADMIN");
    private final SaleRepository sales;
    private final PriceRepository prices;
    private final ReferenceChecker references;
    private final InventoryClient inventory;
    private final TransactionTemplate tx;

    public SaleService(SaleRepository sales, PriceRepository prices, ReferenceChecker references,
                       InventoryClient inventory, TransactionTemplate tx) {
        this.sales = sales;
        this.prices = prices;
        this.references = references;
        this.inventory = inventory;
        this.tx = tx;
    }

    public SaleResult create(Caller caller, UUID companyId, String clientKey, SaleRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, SELLER_ROLES);
        String key = requireKey(clientKey);
        Map<UUID, BigDecimal> wanted = mergeLines(request.lines());

        // Reintento de una venta ya registrada: se retoma sin crear otra.
        Optional<SaleRow> existing = sales.findByClientKey(companyId, key);
        if (existing.isPresent()) {
            return resume(existing.get(), request.branchId(), wanted);
        }

        references.requireBranch(companyId, request.branchId());
        Map<UUID, BigDecimal> unitPrices = prices.findPrices(companyId, wanted.keySet());
        for (UUID productId : wanted.keySet()) {
            if (!unitPrices.containsKey(productId)) {
                throw ApiException.conflict("El producto " + productId + " no tiene precio asignado");
            }
        }

        SaleRow sale;
        try {
            sale = Objects.requireNonNull(tx.execute(
                    status -> insertSale(caller, companyId, key, request.branchId(), wanted, unitPrices)));
        } catch (DuplicateKeyException e) {
            // Otra petición con la misma clave registró la venta primero.
            SaleRow winner = sales.findByClientKey(companyId, key).orElseThrow(() -> e);
            return resume(winner, request.branchId(), wanted);
        }
        return new SaleResult(settle(sale), true);
    }

    /** Reintenta el descuento de stock de una venta pendiente. */
    public SaleResult confirm(Caller caller, UUID companyId, UUID saleId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, SELLER_ROLES);
        SaleRow sale = sales.findById(companyId, saleId).orElseThrow(ApiException::notFound);
        if (SaleStatus.PENDING.name().equals(sale.status())) {
            return new SaleResult(settle(sale), false);
        }
        return new SaleResult(toResponse(sale, sales.findLines(sale.id())), false);
    }
    /** Anula una venta confirmada: devuelve el stock a inventario exactamente una vez. */
    public SaleResult voidSale(Caller caller, UUID companyId, UUID saleId, String reason) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, VOIDER_ROLES);
        SaleRow sale = sales.findById(companyId, saleId).orElseThrow(ApiException::notFound);
        SaleStatus status = SaleStatus.valueOf(sale.status());
        if (status == SaleStatus.VOIDED) {
            return new SaleResult(toResponse(sale, sales.findLines(sale.id())), false);
        }
        if (status == SaleStatus.CONFIRMED) {
            // Si otra petición ya inició la anulación, esta actualización no cambia nada y se sigue igual.
            sales.markVoidPending(companyId, saleId, blankToNull(reason), caller.userId());
        } else if (status != SaleStatus.VOID_PENDING) {
            throw ApiException.conflict("Solo se puede anular una venta confirmada");
        }
        return new SaleResult(settleVoid(sale), false);
    }

    /** Pide la devolución con una clave derivada de la venta: repetirla nunca devuelve stock dos veces. */
    private SaleResponse settleVoid(SaleRow sale) {
        List<InventoryLine> lines = sales.findLines(sale.id()).stream()
                .map(line -> new InventoryLine(line.productId(), line.quantity()))
                .toList();
        IssueOutcome outcome = inventory.returnStock(sale.companyId(), sale.branchId(), "void-" + sale.id(),
                "anulación de la venta " + sale.id(), lines);
        switch (outcome.result()) {
            case APPLIED -> sales.markVoided(sale.companyId(), sale.id());
            case REJECTED -> {
                sales.revertVoid(sale.companyId(), sale.id());
                throw ApiException.conflict("Inventario rechazó la devolución: " + outcome.reason());
            }
            case UNAVAILABLE -> {
                // Resultado incierto: la venta sigue VOID_PENDING y se puede reintentar.
            }
        }
        SaleRow current = sales.findById(sale.companyId(), sale.id()).orElseThrow(ApiException::notFound);
        return toResponse(current, sales.findLines(current.id()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public SaleResponse get(Caller caller, UUID companyId, UUID saleId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, READER_ROLES);
        SaleRow sale = sales.findById(companyId, saleId).orElseThrow(ApiException::notFound);
        return toResponse(sale, sales.findLines(sale.id()));
    }

    public List<SaleResponse> list(Caller caller, UUID companyId, int page, int size) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, READER_ROLES);
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        return sales.findRecent(companyId, limit, offset).stream()
                .map(sale -> toResponse(sale, sales.findLines(sale.id())))
                .toList();
    }

    private SaleRow insertSale(Caller caller, UUID companyId, String key, UUID branchId,
                               Map<UUID, BigDecimal> wanted, Map<UUID, BigDecimal> unitPrices) {
        BigDecimal total = BigDecimal.ZERO;
        Map<UUID, BigDecimal> lineTotals = new TreeMap<>();
        for (Map.Entry<UUID, BigDecimal> entry : wanted.entrySet()) {
            // Regla de redondeo: cada línea a 2 decimales (HALF_UP) y el total es la suma de las líneas.
            BigDecimal lineTotal = entry.getValue().multiply(unitPrices.get(entry.getKey()))
                    .setScale(2, RoundingMode.HALF_UP);
            if (lineTotal.compareTo(MAX_AMOUNT) > 0) {
                throw ApiException.badRequest("El importe de una línea excede el máximo permitido");
            }
            lineTotals.put(entry.getKey(), lineTotal);
            total = total.add(lineTotal);
        }
        if (total.compareTo(MAX_AMOUNT) > 0) {
            throw ApiException.badRequest("El total de la venta excede el máximo permitido");
        }
        SaleRow sale = sales.insertSale(companyId, branchId, total, key, caller.userId());
        for (Map.Entry<UUID, BigDecimal> entry : wanted.entrySet()) {
            sales.insertLine(sale.id(), entry.getKey(), entry.getValue(), unitPrices.get(entry.getKey()),
                    lineTotals.get(entry.getKey()));
        }
        return sale;
    }

    private SaleResult resume(SaleRow existing, UUID branchId, Map<UUID, BigDecimal> wanted) {
        List<LineRow> stored = sales.findLines(existing.id());
        boolean sameSale = existing.branchId().equals(branchId)
                && stored.size() == wanted.size()
                && stored.stream().allMatch(line -> wanted.containsKey(line.productId())
                && wanted.get(line.productId()).compareTo(line.quantity()) == 0);
        if (!sameSale) {
            throw ApiException.conflict("La clave de idempotencia ya se usó con otra venta");
        }
        if (SaleStatus.PENDING.name().equals(existing.status())) {
            return new SaleResult(settle(existing), false);
        }
        return new SaleResult(toResponse(existing, stored), false);
    }

    /** Pide el descuento a inventario con una clave derivada de la venta: repetirlo nunca descuenta dos veces. */
    private SaleResponse settle(SaleRow sale) {
        List<InventoryLine> lines = sales.findLines(sale.id()).stream()
                .map(line -> new InventoryLine(line.productId(), line.quantity()))
                .toList();
        IssueOutcome outcome = inventory.issue(sale.companyId(), sale.branchId(), "sale-" + sale.id(),
                "venta " + sale.id(), lines);
        switch (outcome.result()) {
            case APPLIED -> sales.markConfirmed(sale.companyId(), sale.id());
            case REJECTED -> sales.markRejected(sale.companyId(), sale.id(), outcome.reason());
            case UNAVAILABLE -> {
                // Resultado incierto: la venta sigue PENDING y se puede reintentar.
            }
        }
        SaleRow current = sales.findById(sale.companyId(), sale.id()).orElseThrow(ApiException::notFound);
        return toResponse(current, sales.findLines(current.id()));
    }

    private static SaleResponse toResponse(SaleRow sale, List<LineRow> lines) {
        return new SaleResponse(sale.id(), sale.companyId(), sale.branchId(), SaleStatus.valueOf(sale.status()),
                sale.total(), sale.rejectionReason(), sale.createdAt().toInstant(),
                lines.stream().map(line -> new SaleLineResponse(
                        line.productId(), line.quantity(), line.unitPrice(), line.lineTotal())).toList());
    }

    /** Suma las líneas repetidas y las ordena por producto. */
    private static Map<UUID, BigDecimal> mergeLines(List<SaleLineRequest> lines) {
        Map<UUID, BigDecimal> totals = new TreeMap<>();
        for (SaleLineRequest line : lines) {
            if (line.quantity().signum() <= 0) {
                throw ApiException.badRequest("La cantidad debe ser mayor que cero");
            }
            totals.merge(line.productId(), line.quantity(), BigDecimal::add);
        }
        for (BigDecimal quantity : totals.values()) {
            if (quantity.compareTo(MAX_QUANTITY) > 0) {
                throw ApiException.badRequest("La cantidad total de un producto excede el máximo permitido");
            }
        }
        return totals;
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.trim().length() > MAX_KEY_LENGTH) {
            throw ApiException.badRequest("Idempotency-Key es obligatoria y admite hasta 100 caracteres");
        }
        return key.trim();
    }

    private static void requireRole(Caller caller, Set<String> allowed) {
        if (!caller.platformAdmin() && caller.roles().stream().noneMatch(allowed::contains)) {
            throw ApiException.forbidden();
        }
    }
}