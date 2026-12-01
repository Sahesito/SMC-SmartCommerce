package com.smartcommerce.inventory.reference;

import java.util.UUID;

/** Comprobaciones contra otros servicios: el producto existe en el catálogo y la sucursal es de la empresa. */
public interface ReferenceChecker {

    /** Estado del producto en el catálogo. Lanza 404 si no existe y 503 si el catálogo no responde. */
    String productStatus(UUID companyId, UUID productId);

    /** Lanza 404 si la sucursal no pertenece a la empresa y 503 si identity no responde. */
    void requireBranch(UUID companyId, UUID branchId);
}