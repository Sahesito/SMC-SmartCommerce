package com.smartcommerce.inventory.stock;

import com.smartcommerce.inventory.reference.ReferenceChecker;
import com.smartcommerce.inventory.stock.StockRepository.MovementRow;
import com.smartcommerce.inventory.stock.StockRepository.StockRow;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class InventoryService {

    private static final Set<String> WRITER_ROLES = Set.of("COMPANY_ADMIN", "OPERATIONS_MANAGER", "WAREHOUSE_KEEPER");
    private static final Set<String> ISSUER_ROLES =
            Set.of("COMPANY_ADMIN", "OPERATIONS_MANAGER", "WAREHOUSE_KEEPER", "STORE_MANAGER", "CASHIER");
    private static final Set<String> RETURNER_ROLES =
            Set.of("COMPANY_ADMIN", "OPERATIONS_MANAGER", "WAREHOUSE_KEEPER", "STORE_MANAGER");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999.999");
    private static final int MAX_BATCH_KEY_LENGTH = 60;

    private final StockRepository stock;
    private final ReferenceChecker references;
    private final TransactionTemplate tx;

    public InventoryService(StockRepository stock, ReferenceChecker references, TransactionTemplate tx) {
        this.stock = stock;
        this.references = references;
        this.tx = tx;
    }

    public MovementResult record(Caller caller, UUID companyId, String idempotencyKey, MovementRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, WRITER_ROLES);
        String key = requireKey(idempotencyKey);
        BigDecimal delta = signedDelta(request);

        // Reintento de una operación ya aplicada: se responde sin tocar stock ni otros servicios.
        Optional<MovementRow> existing = stock.findByIdempotencyKey(companyId, key);
        if (existing.isPresent()) {
            return replay(existing.get(), request, delta);
        }

        String productStatus = references.productStatus(companyId, request.productId());
        references.requireBranch(companyId, request.branchId());
        if (request.type() == MovementType.RECEIPT && !"ACTIVE".equals(productStatus)) {
            throw ApiException.conflict("El producto está inactivo: no admite nuevas entradas");
        }

        try {
            return Objects.requireNonNull(tx.execute(status -> apply(caller, companyId, key, request, delta)));
        } catch (RuntimeException e) {
            // Si otra petición con la misma clave ganó la carrera, su transacción quedó confirmada y la
            // nuestra se revirtió completa (por clave repetida o por haberse quedado sin stock): la
            // respuesta correcta es el resultado de la ganadora, no un error.
            Optional<MovementRow> winner = stock.findByIdempotencyKey(companyId, key);
            if (winner.isPresent()) {
                return replay(winner.get(), request, delta);
            }
            throw e;
        }
    }

    /** Salida de varias líneas en una sola transacción: se aplican todas o ninguna. */
    public IssueResult issue(Caller caller, UUID companyId, String batchKey, IssueRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, ISSUER_ROLES);
        String key = requireBatchKey(batchKey);
        List<IssueLine> lines = mergeLines(request.lines());

        List<MovementRow> stored = stock.findByBatchKey(companyId, key);
        if (!stored.isEmpty()) {
            return replayBatch(stored, request.branchId(), lines, MovementType.ISSUE);
        }

        checkReferences(companyId, request.branchId(), lines);

        try {
            return Objects.requireNonNull(tx.execute(status -> applyBatch(caller, companyId, key, request, lines)));
        } catch (RuntimeException e) {
            List<MovementRow> winner = stock.findByBatchKey(companyId, key);
            if (!winner.isEmpty()) {
                return replayBatch(winner, request.branchId(), lines, MovementType.ISSUE);
            }
            throw e;
        }
    }

    /** Devolución de varias líneas en una sola transacción: se aplican todas o ninguna. */
    public IssueResult returnStock(Caller caller, UUID companyId, String batchKey, IssueRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireRole(caller, RETURNER_ROLES);
        String key = requireBatchKey(batchKey);
        List<IssueLine> lines = mergeLines(request.lines());

        List<MovementRow> stored = stock.findByBatchKey(companyId, key);
        if (!stored.isEmpty()) {
            return replayBatch(stored, request.branchId(), lines, MovementType.RETURN);
        }

        checkReferences(companyId, request.branchId(), lines);

        try {
            return Objects.requireNonNull(tx.execute(status -> applyReturn(caller, companyId, key, request, lines)));
        } catch (RuntimeException e) {
            List<MovementRow> winner = stock.findByBatchKey(companyId, key);
            if (!winner.isEmpty()) {
                return replayBatch(winner, request.branchId(), lines, MovementType.RETURN);
            }
            throw e;
        }
    }

    public List<StockRow> stockOf(Caller caller, UUID companyId, UUID branchId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        return stock.findStock(companyId, branchId);
    }

    public List<MovementRow> history(Caller caller, UUID companyId, UUID branchId, UUID productId,
                                     int page, int size) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        return stock.findHistory(companyId, branchId, productId, limit, offset);
    }

    private void checkReferences(UUID companyId, UUID branchId, List<IssueLine> lines) {
        for (IssueLine line : lines) {
            references.productStatus(companyId, line.productId());
        }
        references.requireBranch(companyId, branchId);
    }

    private MovementResult apply(Caller caller, UUID companyId, String key, MovementRequest request,
                                 BigDecimal delta) {
        BigDecimal resulting;
        if (delta.signum() > 0) {
            resulting = stock.increase(companyId, request.branchId(), request.productId(), delta);
        } else {
            resulting = stock.decrease(companyId, request.branchId(), request.productId(), delta.negate())
                    .orElseThrow(() -> ApiException.conflict("Stock insuficiente"));
        }
        MovementRow row = stock.insertMovement(companyId, request.branchId(), request.productId(),
                request.type().name(), delta, resulting, blankToNull(request.reason()), key, caller.userId());
        return new MovementResult(MovementResponse.from(row), true);
    }

    private IssueResult applyBatch(Caller caller, UUID companyId, String batchKey, IssueRequest request,
                                   List<IssueLine> lines) {
        List<MovementResponse> movements = new ArrayList<>();
        for (IssueLine line : lines) {
            BigDecimal resulting = stock.decrease(companyId, request.branchId(), line.productId(), line.quantity())
                    .orElseThrow(() -> ApiException.conflict("Stock insuficiente para el producto " + line.productId()));
            MovementRow row = stock.insertMovementInBatch(companyId, request.branchId(), line.productId(),
                    MovementType.ISSUE.name(), line.quantity().negate(), resulting, blankToNull(request.reason()),
                    batchKey + "#" + line.productId(), caller.userId(), batchKey);
            movements.add(MovementResponse.from(row));
        }
        return new IssueResult(movements, true);
    }

    private IssueResult applyReturn(Caller caller, UUID companyId, String batchKey, IssueRequest request,
                                    List<IssueLine> lines) {
        List<MovementResponse> movements = new ArrayList<>();
        for (IssueLine line : lines) {
            BigDecimal resulting = stock.increase(companyId, request.branchId(), line.productId(), line.quantity());
            MovementRow row = stock.insertMovementInBatch(companyId, request.branchId(), line.productId(),
                    MovementType.RETURN.name(), line.quantity(), resulting, blankToNull(request.reason()),
                    batchKey + "#" + line.productId(), caller.userId(), batchKey);
            movements.add(MovementResponse.from(row));
        }
        return new IssueResult(movements, true);
    }

    private static MovementResult replay(MovementRow stored, MovementRequest request, BigDecimal delta) {
        boolean sameOperation = stored.branchId().equals(request.branchId())
                && stored.productId().equals(request.productId())
                && stored.type().equals(request.type().name())
                && stored.quantityDelta().compareTo(delta) == 0;
        if (!sameOperation) {
            throw ApiException.conflict("La clave de idempotencia ya se usó con otra operación");
        }
        return new MovementResult(MovementResponse.from(stored), false);
    }

    private static IssueResult replayBatch(List<MovementRow> stored, UUID branchId, List<IssueLine> lines,
                                           MovementType type) {
        Map<UUID, BigDecimal> storedByProduct = stored.stream()
                .filter(m -> m.branchId().equals(branchId) && type.name().equals(m.type()))
                .collect(Collectors.toMap(MovementRow::productId, MovementRow::quantityDelta, BigDecimal::add));
        boolean sameOperation = stored.size() == lines.size()
                && storedByProduct.size() == lines.size()
                && lines.stream().allMatch(line -> {
            BigDecimal delta = storedByProduct.get(line.productId());
            BigDecimal expected = type == MovementType.ISSUE ? line.quantity().negate() : line.quantity();
            return delta != null && delta.compareTo(expected) == 0;
        });
        if (!sameOperation) {
            throw ApiException.conflict("La clave de idempotencia ya se usó con otra operación");
        }
        return new IssueResult(stored.stream().map(MovementResponse::from).toList(), false);
    }

    /** Suma las líneas repetidas y las ordena por producto: todas las transacciones bloquean en el mismo orden. */
    private static List<IssueLine> mergeLines(List<IssueLine> lines) {
        Map<UUID, BigDecimal> totals = new TreeMap<>();
        for (IssueLine line : lines) {
            requirePositive(line.quantity());
            totals.merge(line.productId(), line.quantity(), BigDecimal::add);
        }
        List<IssueLine> merged = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : totals.entrySet()) {
            if (entry.getValue().compareTo(MAX_QUANTITY) > 0) {
                throw ApiException.badRequest("La cantidad total de un producto excede el máximo permitido");
            }
            merged.add(new IssueLine(entry.getKey(), entry.getValue()));
        }
        return merged;
    }

    private static BigDecimal signedDelta(MovementRequest request) {
        BigDecimal quantity = request.quantity();
        return switch (request.type()) {
            case RECEIPT -> {
                requirePositive(quantity);
                yield quantity;
            }
            case ISSUE -> {
                requirePositive(quantity);
                yield quantity.negate();
            }
            case ADJUSTMENT -> {
                if (quantity.signum() == 0) {
                    throw ApiException.badRequest("El ajuste no puede ser cero");
                }
                yield quantity;
            }
            case RETURN -> throw ApiException.badRequest("Las devoluciones se registran en /inventory/returns");
        };
    }

    private static void requirePositive(BigDecimal quantity) {
        if (quantity.signum() <= 0) {
            throw ApiException.badRequest("La cantidad debe ser mayor que cero");
        }
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.trim().length() > 100) {
            throw ApiException.badRequest("Idempotency-Key es obligatoria y admite hasta 100 caracteres");
        }
        return key.trim();
    }

    private static String requireBatchKey(String key) {
        if (key == null || key.isBlank() || key.trim().length() > MAX_BATCH_KEY_LENGTH) {
            throw ApiException.badRequest(
                    "Idempotency-Key es obligatoria y admite hasta 60 caracteres en las salidas y devoluciones múltiples");
        }
        return key.trim();
    }

    private static void requireRole(Caller caller, Set<String> allowed) {
        if (!caller.platformAdmin() && caller.roles().stream().noneMatch(allowed::contains)) {
            throw ApiException.forbidden();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}