package com.smartcommerce.identity.security;

import com.smartcommerce.identity.common.ApiException;

import java.util.UUID;

/** Reglas de acceso por empresa en un solo lugar. */
public final class TenantGuard {

    public static final String COMPANY_ADMIN = "COMPANY_ADMIN";

    private TenantGuard() {
    }

    public static void requirePlatformAdmin(Caller caller) {
        if (!caller.platformAdmin()) {
            throw ApiException.forbidden();
        }
    }

    /** Una empresa ajena se responde como "no encontrada" para no revelar que existe. */
    public static void requireCompanyAccess(Caller caller, UUID companyId) {
        if (caller.platformAdmin()) {
            return;
        }
        if (caller.tenantId() == null || !caller.tenantId().equals(companyId)) {
            throw ApiException.notFound();
        }
    }

    public static void requireCompanyAdmin(Caller caller) {
        if (!caller.platformAdmin() && !caller.hasRole(COMPANY_ADMIN)) {
            throw ApiException.forbidden();
        }
    }
}