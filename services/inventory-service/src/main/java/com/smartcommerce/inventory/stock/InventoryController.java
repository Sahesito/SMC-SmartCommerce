package com.smartcommerce.inventory.stock;

import com.smartcommerce.platform.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}/inventory")
public class InventoryController {

    private final InventoryService service;
    private final CallerProvider callers;

    public InventoryController(InventoryService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    /** 201 si se aplicó el movimiento; 200 si es el reintento de una petición ya aplicada. */
    @PostMapping("/movements")
    public ResponseEntity<MovementResponse> record(@PathVariable UUID companyId,
                                                   @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                   @Valid @RequestBody MovementRequest request) {
        MovementResult result = service.record(callers.current(), companyId, idempotencyKey, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.movement());
    }

    @GetMapping("/stock")
    public List<StockLevelResponse> stock(@PathVariable UUID companyId, @RequestParam UUID branchId) {
        return service.stockOf(callers.current(), companyId, branchId).stream()
                .map(StockLevelResponse::from).toList();
    }

    @GetMapping("/movements")
    public List<MovementResponse> history(@PathVariable UUID companyId,
                                          @RequestParam UUID branchId,
                                          @RequestParam UUID productId,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "50") int size) {
        return service.history(callers.current(), companyId, branchId, productId, page, size).stream()
                .map(MovementResponse::from).toList();
    }

    /** 201 si se aplicó el lote; 200 si es el reintento de un lote ya aplicado. */
    @PostMapping("/issues")
    public ResponseEntity<List<MovementResponse>> issue(@PathVariable UUID companyId,
                                                        @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                        @Valid @RequestBody IssueRequest request) {
        IssueResult result = service.issue(callers.current(), companyId, idempotencyKey, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.movements());
    }

    /** 201 si se aplicó la devolución; 200 si es el reintento de una devolución ya aplicada. */
    @PostMapping("/returns")
    public ResponseEntity<List<MovementResponse>> returns(@PathVariable UUID companyId,
                                                          @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                          @Valid @RequestBody IssueRequest request) {
        IssueResult result = service.returnStock(callers.current(), companyId, idempotencyKey, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.movements());
    }
}