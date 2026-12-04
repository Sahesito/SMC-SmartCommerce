package com.smartcommerce.sales.price;

import com.smartcommerce.platform.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}")
public class PriceController {

    private final PriceService service;
    private final CallerProvider callers;

    public PriceController(PriceService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    @PutMapping("/prices/{productId}")
    public PriceResponse set(@PathVariable UUID companyId, @PathVariable UUID productId,
                             @Valid @RequestBody PriceRequest request) {
        return PriceResponse.from(service.set(callers.current(), companyId, productId, request.unitPrice()));
    }

    @GetMapping("/prices")
    public List<PriceResponse> list(@PathVariable UUID companyId) {
        return service.list(callers.current(), companyId).stream().map(PriceResponse::from).toList();
    }
}