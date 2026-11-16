package com.smartcommerce.identity.access;

import com.smartcommerce.identity.auth.RefreshTokenRepository;
import com.smartcommerce.identity.common.ActiveStatus;
import com.smartcommerce.identity.common.ApiException;
import com.smartcommerce.identity.organization.BranchRepository;
import com.smartcommerce.identity.organization.CompanyRepository;
import com.smartcommerce.identity.security.Caller;
import com.smartcommerce.identity.security.TenantGuard;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class MemberService {

    private final UserAccountRepository users;
    private final MembershipRepository memberships;
    private final RoleRepository roles;
    private final BranchRepository branches;
    private final CompanyRepository companies;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final Clock clock;

    public MemberService(UserAccountRepository users, MembershipRepository memberships, RoleRepository roles,
                         BranchRepository branches, CompanyRepository companies,
                         RefreshTokenRepository refreshTokens, PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.memberships = memberships;
        this.roles = roles;
        this.branches = branches;
        this.companies = companies;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<MemberResponse> list(Caller caller, UUID companyId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        requireCompanyExists(companyId);

        List<Membership> companyMemberships = memberships.findByCompanyId(companyId);
        Map<UUID, UserAccount> userById = users
                .findAllById(companyMemberships.stream().map(Membership::getUserId).distinct().toList())
                .stream().collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        Map<UUID, Role> roleById = roles
                .findAllById(companyMemberships.stream().map(Membership::getRoleId).distinct().toList())
                .stream().collect(Collectors.toMap(Role::getId, Function.identity()));

        return companyMemberships.stream()
                .map(m -> toResponse(m, userById.get(m.getUserId()), roleById.get(m.getRoleId())))
                .sorted(Comparator.comparing(MemberResponse::email))
                .toList();
    }

    @Transactional
    public MemberResponse create(Caller caller, UUID companyId, CreateUserRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        requireCompanyExists(companyId);

        Role role = findRole(request.roleCode());
        requireBranchOfCompany(request.branchId(), companyId);

        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw ApiException.conflict("El correo ya está registrado");
        }
        UserAccount user = users.save(
                new UserAccount(email, encoder.encode(request.password()), request.fullName().trim()));
        Membership membership = memberships.save(
                new Membership(user.getId(), companyId, request.branchId(), role.getId()));
        return toResponse(membership, user, role);
    }

    @Transactional
    public MemberResponse updateMembership(Caller caller, UUID companyId, UUID membershipId,
                                           UpdateMembershipRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);

        Membership membership = memberships.findByIdAndCompanyId(membershipId, companyId)
                .orElseThrow(ApiException::notFound);
        Role newRole = findRole(request.roleCode());
        requireBranchOfCompany(request.branchId(), companyId);

        // Invariante: la empresa siempre conserva al menos un administrador activo.
        Role adminRole = findRole(TenantGuard.COMPANY_ADMIN);
        boolean wasActiveAdmin = membership.getStatus() == ActiveStatus.ACTIVE
                && membership.getRoleId().equals(adminRole.getId());
        boolean staysActiveAdmin = request.status() == ActiveStatus.ACTIVE
                && newRole.getId().equals(adminRole.getId());
        if (wasActiveAdmin && !staysActiveAdmin
                && memberships.countByCompanyIdAndRoleIdAndStatus(companyId, adminRole.getId(),
                ActiveStatus.ACTIVE) <= 1) {
            throw ApiException.conflict("La empresa debe conservar al menos un administrador activo");
        }

        membership.setRoleId(newRole.getId());
        membership.setBranchId(request.branchId());
        membership.setStatus(request.status());
        // Los nuevos permisos se aplican en el próximo refresh: se cierran las sesiones de esa empresa.
        refreshTokens.revokeActiveByUserIdAndCompanyId(membership.getUserId(), companyId, clock.instant());

        UserAccount user = users.findById(membership.getUserId()).orElseThrow(ApiException::notFound);
        return toResponse(membership, user, newRole);
    }

    private Role findRole(String code) {
        return roles.findByCode(code).orElseThrow(() -> ApiException.badRequest("Rol desconocido: " + code));
    }

    private void requireBranchOfCompany(UUID branchId, UUID companyId) {
        if (branchId != null) {
            branches.findByIdAndCompanyId(branchId, companyId).orElseThrow(ApiException::notFound);
        }
    }

    private void requireCompanyExists(UUID companyId) {
        if (!companies.existsById(companyId)) {
            throw ApiException.notFound();
        }
    }

    private static MemberResponse toResponse(Membership membership, UserAccount user, Role role) {
        return new MemberResponse(membership.getId(), user.getId(), user.getEmail(), user.getFullName(),
                role.getCode(), membership.getBranchId(), membership.getStatus());
    }
}