package com.smartcommerce.platform.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantGuardTest {

    private static final UUID COMPANY_A = UUID.randomUUID();
    private static final UUID COMPANY_B = UUID.randomUUID();

    private static Caller adminOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("COMPANY_ADMIN"));
    }

    private static Caller cashierOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("CASHIER"));
    }

    private static Caller platform() {
        return new Caller(UUID.randomUUID(), null, true, Set.of());
    }

    @Test
    void accesoAEmpresaPropia() {
        assertThatCode(() -> TenantGuard.requireCompanyAccess(adminOf(COMPANY_A), COMPANY_A))
                .doesNotThrowAnyException();
    }

    @Test
    void accesoAEmpresaAjenaDa404() {
        assertThatThrownBy(() -> TenantGuard.requireCompanyAccess(adminOf(COMPANY_A), COMPANY_B))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void administradorDePlataformaAccedeCualquierEmpresa() {
        assertThatCode(() -> TenantGuard.requireCompanyAccess(platform(), COMPANY_B))
                .doesNotThrowAnyException();
    }

    @Test
    void cajeroNoPuedeEjercerRolDeAdministrador() {
        assertThatThrownBy(() -> TenantGuard.requireCompanyAdmin(cashierOf(COMPANY_A)))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void administradorDeEmpresaPuede() {
        assertThatCode(() -> TenantGuard.requireCompanyAdmin(adminOf(COMPANY_A)))
                .doesNotThrowAnyException();
    }
}