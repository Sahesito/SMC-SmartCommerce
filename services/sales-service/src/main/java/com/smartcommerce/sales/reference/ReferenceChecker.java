package com.smartcommerce.sales.reference;

import java.util.UUID;

/** Comprobaciones contra otros servicios. Lanzan 404 si no existe y 503 si el servicio no responde. */
public interface ReferenceChecker {

    void requireBranch(UUID companyId, UUID branchId);

    void requireProduct(UUID companyId, UUID productId);
}