package com.smartcommerce.sales.price;

import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.platform.security.TenantGuard;
import com.smartcommerce.sales.price.PriceRepository.PriceRow;
import com.smartcommerce.sales.reference.ReferenceChecker;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Precios provisionales: cuando exista un servicio de precios, esta tabla se traslada allí. */
@Service
public class PriceService {

    private final PriceRepository prices;
    private final ReferenceChecker references;

    public PriceService(PriceRepository prices, ReferenceChecker references) {
        this.prices = prices;
        this.references = references;
    }

    public PriceRow set(Caller caller, UUID companyId, UUID productId, BigDecimal unitPrice) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        references.requireProduct(companyId, productId);
        return prices.upsert(companyId, productId, unitPrice);
    }

    public List<PriceRow> list(Caller caller, UUID companyId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        return prices.findAll(companyId);
    }
}