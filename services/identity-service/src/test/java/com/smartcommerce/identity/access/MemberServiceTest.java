package com.smartcommerce.identity.access;

import com.smartcommerce.identity.auth.RefreshTokenRepository;
import com.smartcommerce.identity.common.ActiveStatus;
import com.smartcommerce.identity.common.ApiException;
import com.smartcommerce.identity.organization.BranchRepository;
import com.smartcommerce.identity.organization.CompanyRepository;
import com.smartcommerce.identity.security.Caller;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemberServiceTest {

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final MemberService service = new MemberService(
            users, memberships, roles, branches, companies, refreshTokens, encoder, Clock.systemUTC());

    private final UUID companyA = UUID.randomUUID();
    private final UUID companyB = UUID.randomUUID();

    private static Caller adminOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("COMPANY_ADMIN"));
    }

    private static Caller cashierOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("CASHIER"));
    }

    private static CreateUserRequest request(String email, String roleCode, UUID branchId) {
        return new CreateUserRequest(email, "Nombre Completo", "ClaveInicial2026", roleCode, branchId);
    }

    private static Role role(String code) {
        Role role = BeanUtils.instantiateClass(Role.class);
        ReflectionTestUtils.setField(role, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(role, "code", code);
        return role;
    }

    private static void assertStatus(Throwable error, HttpStatus expected) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }

    @Test
    void crearUnUsuarioEnOtraEmpresaDa404YNoTocaDatos() {
        assertThatThrownBy(() -> service.create(adminOf(companyA), companyB, request("x@a.com", "CASHIER", null)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(users, memberships, roles, branches, companies, refreshTokens);
    }

    @Test
    void unCajeroNoPuedeListarNiCrearUsuarios() {
        assertThatThrownBy(() -> service.list(cashierOf(companyA), companyA))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.create(cashierOf(companyA), companyA, request("x@a.com", "CASHIER", null)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(users, memberships);
    }

    @Test
    void unaSucursalDeOtraEmpresaNoSePuedeAsignar() {
        UUID foreignBranch = UUID.randomUUID();
        when(companies.existsById(companyA)).thenReturn(true);
        when(roles.findByCode("CASHIER")).thenReturn(Optional.of(role("CASHIER")));
        when(branches.findByIdAndCompanyId(foreignBranch, companyA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(adminOf(companyA), companyA,
                request("nuevo@empresa.com", "CASHIER", foreignBranch)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verify(users, never()).save(any());
    }

    @Test
    void unCorreoYaRegistradoDa409() {
        when(companies.existsById(companyA)).thenReturn(true);
        when(roles.findByCode("CASHIER")).thenReturn(Optional.of(role("CASHIER")));
        when(users.findByEmailIgnoreCase("existe@empresa.com"))
                .thenReturn(Optional.of(new UserAccount("existe@empresa.com", "hash", "Otro")));

        assertThatThrownBy(() -> service.create(adminOf(companyA), companyA,
                request("Existe@Empresa.com", "CASHIER", null)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verify(users, never()).save(any());
    }

    @Test
    void laContrasenaSeGuardaConHashYElCorreoEnMinusculas() {
        when(companies.existsById(companyA)).thenReturn(true);
        when(roles.findByCode("CASHIER")).thenReturn(Optional.of(role("CASHIER")));
        when(users.findByEmailIgnoreCase("nuevo@empresa.com")).thenReturn(Optional.empty());
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(memberships.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(adminOf(companyA), companyA, request(" Nuevo@Empresa.com ", "CASHIER", null));

        ArgumentCaptor<UserAccount> saved = ArgumentCaptor.forClass(UserAccount.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("nuevo@empresa.com");
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo("ClaveInicial2026").startsWith("$2");
        assertThat(encoder.matches("ClaveInicial2026", saved.getValue().getPasswordHash())).isTrue();
    }

    @Test
    void elUltimoAdministradorActivoNoPuedeSerDegradado() {
        Role admin = role("COMPANY_ADMIN");
        Role cashier = role("CASHIER");
        Membership membership = new Membership(UUID.randomUUID(), companyA, null, admin.getId());
        ReflectionTestUtils.setField(membership, "id", UUID.randomUUID());
        when(memberships.findByIdAndCompanyId(membership.getId(), companyA)).thenReturn(Optional.of(membership));
        when(roles.findByCode("CASHIER")).thenReturn(Optional.of(cashier));
        when(roles.findByCode("COMPANY_ADMIN")).thenReturn(Optional.of(admin));
        when(memberships.countByCompanyIdAndRoleIdAndStatus(companyA, admin.getId(), ActiveStatus.ACTIVE))
                .thenReturn(1L);

        assertThatThrownBy(() -> service.updateMembership(adminOf(companyA), companyA, membership.getId(),
                new UpdateMembershipRequest("CASHIER", null, ActiveStatus.ACTIVE)))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        assertThat(membership.getRoleId()).isEqualTo(admin.getId());
    }

    @Test
    void cambiarElRolRevocaLosRefreshTokensDelUsuarioEnEsaEmpresa() {
        Role admin = role("COMPANY_ADMIN");
        Role cashier = role("CASHIER");
        UUID userId = UUID.randomUUID();
        UserAccount user = new UserAccount("ana@empresa.com", "hash", "Ana");
        ReflectionTestUtils.setField(user, "id", userId);
        Membership membership = new Membership(userId, companyA, null, admin.getId());
        ReflectionTestUtils.setField(membership, "id", UUID.randomUUID());
        when(memberships.findByIdAndCompanyId(membership.getId(), companyA)).thenReturn(Optional.of(membership));
        when(roles.findByCode("CASHIER")).thenReturn(Optional.of(cashier));
        when(roles.findByCode("COMPANY_ADMIN")).thenReturn(Optional.of(admin));
        when(memberships.countByCompanyIdAndRoleIdAndStatus(companyA, admin.getId(), ActiveStatus.ACTIVE))
                .thenReturn(2L);
        when(users.findById(userId)).thenReturn(Optional.of(user));

        MemberResponse response = service.updateMembership(adminOf(companyA), companyA, membership.getId(),
                new UpdateMembershipRequest("CASHIER", null, ActiveStatus.ACTIVE));

        assertThat(response.roleCode()).isEqualTo("CASHIER");
        verify(refreshTokens).revokeActiveByUserIdAndCompanyId(eq(userId), eq(companyA), any());
    }
}