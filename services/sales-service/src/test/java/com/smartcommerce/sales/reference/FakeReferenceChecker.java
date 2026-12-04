package com.smartcommerce.sales.reference;

import com.smartcommerce.platform.security.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sustituto de RestReferenceChecker en las pruebas: todo existe, salvo los productos que se marquen. */
@Component
@ConditionalOnProperty(name = "smartcommerce.remote.mode", havingValue = "fake")
public class FakeReferenceChecker implements ReferenceChecker {

    private static final Set<UUID> MISSING_PRODUCTS = ConcurrentHashMap.newKeySet();

    public static void markProductMissing(UUID productId) {
        MISSING_PRODUCTS.add(productId);
    }

    @Override
    public void requireBranch(UUID companyId, UUID branchId) {
        // En las pruebas toda sucursal existe.
    }

    @Override
    public void requireProduct(UUID companyId, UUID productId) {
        if (MISSING_PRODUCTS.contains(productId)) {
            throw ApiException.notFound();
        }
    }
}