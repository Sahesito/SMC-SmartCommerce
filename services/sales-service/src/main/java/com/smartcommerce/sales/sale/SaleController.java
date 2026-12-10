package com.smartcommerce.sales.sale;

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
@RequestMapping("/api/companies/{companyId}")
public class SaleController {

    private final SaleService service;
    private final CallerProvider callers;

    public SaleController(SaleService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    /** 201 confirmada; 200 si es un reintento ya confirmado; 202 pendiente; 409 rechazada. */
    @PostMapping("/sales")
    public ResponseEntity<SaleResponse> create(@PathVariable UUID companyId,
                                               @RequestHeader("Idempotency-Key") String idempotencyKey,
                                               @Valid @RequestBody SaleRequest request) {
        return answer(service.create(callers.current(), companyId, idempotencyKey, request));
    }

    @PostMapping("/sales/{saleId}/confirm")
    public ResponseEntity<SaleResponse> confirm(@PathVariable UUID companyId, @PathVariable UUID saleId) {
        return answer(service.confirm(callers.current(), companyId, saleId));
    }

    @GetMapping("/sales/{saleId}")
    public SaleResponse get(@PathVariable UUID companyId, @PathVariable UUID saleId) {
        return service.get(callers.current(), companyId, saleId);
    }

    @GetMapping("/sales")
    public List<SaleResponse> list(@PathVariable UUID companyId,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size) {
        return service.list(callers.current(), companyId, page, size);
    }

    /** 200 anulada (o ya anulada); 202 anulación pendiente; 409 si no se puede anular. */
    @PostMapping("/sales/{saleId}/void")
    public ResponseEntity<SaleResponse> voidSale(@PathVariable UUID companyId, @PathVariable UUID saleId,
                                                 @Valid @RequestBody(required = false) VoidRequest request) {
        String reason = request == null ? null : request.reason();
        return answer(service.voidSale(callers.current(), companyId, saleId, reason));
    }

    private static ResponseEntity<SaleResponse> answer(SaleResult result) {
        HttpStatus status = switch (result.sale().status()) {
            case CONFIRMED -> result.created() ? HttpStatus.CREATED : HttpStatus.OK;
            case PENDING, VOID_PENDING -> HttpStatus.ACCEPTED;
            case REJECTED -> HttpStatus.CONFLICT;
            case VOIDED -> HttpStatus.OK;
        };
        return ResponseEntity.status(status).body(result.sale());
    }
}