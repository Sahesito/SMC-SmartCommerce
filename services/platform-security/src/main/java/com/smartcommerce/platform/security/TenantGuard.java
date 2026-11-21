package com.smartcommerce.platform.security;

import java.util.UUID;

public final class TenantGuard {

    public static final String COMPANY_ADMIN = "COMPANY_ADMIN";

    private TenantGuard() {}

    public static void requirePlatformAdmin(Caller caller) {
        if (!caller.platformAdmin()) throw ApiException.forbidden();
    }

    public static void requireCompanyAccess(Caller caller, UUID companyId) {
        if (caller.platformAdmin()) return;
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