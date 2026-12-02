package com.smartcommerce.inventory.reference;

import com.smartcommerce.platform.security.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sustituto de RestReferenceChecker en las pruebas: todo existe y está activo, salvo lo que se marque. */
@Component
@ConditionalOnProperty(name = "smartcommerce.references.mode", havingValue = "fake")
public class FakeReferenceChecker implements ReferenceChecker {

    private static final Set<UUID> MISSING = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> INACTIVE = ConcurrentHashMap.newKeySet();

    public static void markMissing(UUID productId) {
        MISSING.add(productId);
    }

    public static void markInactive(UUID productId) {
        INACTIVE.add(productId);
    }

    @Override
    public String productStatus(UUID companyId, UUID productId) {
        if (MISSING.contains(productId)) {
            throw ApiException.notFound();
        }
        return INACTIVE.contains(productId) ? "INACTIVE" : "ACTIVE";
    }

    @Override
    public void requireBranch(UUID companyId, UUID branchId) {
        // En las pruebas toda sucursal existe.
    }
}