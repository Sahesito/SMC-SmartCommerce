package com.smartcommerce.inventory.stock;

import com.smartcommerce.inventory.reference.ReferenceChecker;
import com.smartcommerce.inventory.stock.StockRepository.MovementRow;
import com.smartcommerce.inventory.stock.StockRepository.StockRow;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class InventoryService {

    private static final Set<String> WRITER_ROLES = Set.of("COMPANY_ADMIN", "OPERATIONS_MANAGER", "WAREHOUSE_KEEPER");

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
        requireWriter(caller);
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
        } catch (DuplicateKeyException e) {
            // Otra petición con la misma clave ganó la carrera: su transacción quedó confirmada y la
            // nuestra se revirtió completa, así que el stock no se movió dos veces.
            MovementRow winner = stock.findByIdempotencyKey(companyId, key).orElseThrow(() -> e);
            return replay(winner, request, delta);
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

    private static void requireWriter(Caller caller) {
        if (!caller.platformAdmin() && caller.roles().stream().noneMatch(WRITER_ROLES::contains)) {
            throw ApiException.forbidden();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}