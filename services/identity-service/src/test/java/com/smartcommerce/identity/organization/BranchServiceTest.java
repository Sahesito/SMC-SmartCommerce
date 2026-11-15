package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ApiException;
import com.smartcommerce.identity.security.Caller;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BranchServiceTest {

    private final BranchRepository branches = mock(BranchRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final BranchService service = new BranchService(branches, companies);

    private final UUID companyA = UUID.randomUUID();
    private final UUID companyB = UUID.randomUUID();

    private static Caller adminOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("COMPANY_ADMIN"));
    }

    private static Caller cashierOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("CASHIER"));
    }

    private static Caller platformAdmin() {
        return new Caller(UUID.randomUUID(), null, true, Set.of());
    }

    private static void assertStatus(Throwable error, HttpStatus expected) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }

    @Test
    void listarSucursalesDeOtraEmpresaDa404YNoTocaLaBaseDeDatos() {
        assertThatThrownBy(() -> service.list(adminOf(companyA), companyB))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(branches, companies);
    }

    @Test
    void crearSucursalEnOtraEmpresaDa404AunqueSeaAdministrador() {
        BranchRequest request = new BranchRequest("CEN-01", "Centro", null, null);

        assertThatThrownBy(() -> service.create(adminOf(companyA), companyB, request))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(branches, companies);
    }

    @Test
    void unCajeroNoPuedeCrearSucursalesAunqueSeaDeLaMismaEmpresa() {
        BranchRequest request = new BranchRequest("CEN-01", "Centro", null, null);

        assertThatThrownBy(() -> service.create(cashierOf(companyA), companyA, request))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(branches);
    }

    @Test
    void elAdministradorDeEmpresaCreaSucursalConElCodigoEnMayusculas() {
        when(companies.existsById(companyA)).thenReturn(true);
        when(branches.existsByCompanyIdAndCode(companyA, "CEN-01")).thenReturn(false);
        when(branches.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Branch created = service.create(adminOf(companyA), companyA,
                new BranchRequest("cen-01", " Sucursal Centro ", null, null));

        assertThat(created.getCode()).isEqualTo("CEN-01");
        assertThat(created.getName()).isEqualTo("Sucursal Centro");
        assertThat(created.getCompanyId()).isEqualTo(companyA);
    }

    @Test
    void unCodigoRepetidoEnLaEmpresaDa409() {
        when(companies.existsById(companyA)).thenReturn(true);
        when(branches.existsByCompanyIdAndCode(companyA, "CEN-01")).thenReturn(true);

        assertThatThrownBy(() -> service.create(adminOf(companyA), companyA,
                new BranchRequest("CEN-01", "Centro", null, null)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
    }

    @Test
    void unaSucursalDeOtraEmpresaNoSeAlcanzaPorLaRutaDeLaPropia() {
        UUID branchOfB = UUID.randomUUID();
        when(branches.findByIdAndCompanyId(branchOfB, companyA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(adminOf(companyA), companyA, branchOfB))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verify(branches, never()).findById(any());
    }

    @Test
    void elAdministradorDePlataformaPuedeListarLasSucursalesDeCualquierEmpresa() {
        when(companies.existsById(companyB)).thenReturn(true);
        when(branches.findByCompanyId(companyB)).thenReturn(List.of());

        assertThatCode(() -> service.list(platformAdmin(), companyB)).doesNotThrowAnyException();
    }
}