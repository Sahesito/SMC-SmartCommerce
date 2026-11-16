package com.smartcommerce.identity.auth;

import com.smartcommerce.identity.access.Membership;
import com.smartcommerce.identity.access.MembershipRepository;
import com.smartcommerce.identity.access.Role;
import com.smartcommerce.identity.access.RoleRepository;
import com.smartcommerce.identity.access.UserAccount;
import com.smartcommerce.identity.access.UserAccountRepository;
import com.smartcommerce.identity.access.UserStatus;
import com.smartcommerce.identity.common.ActiveStatus;
import com.smartcommerce.identity.organization.Company;
import com.smartcommerce.identity.organization.CompanyRepository;
import com.smartcommerce.identity.security.JwtProperties;
import com.smartcommerce.identity.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AuthService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final UserAccountRepository users;
    private final MembershipRepository memberships;
    private final RoleRepository roles;
    private final CompanyRepository companies;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final JwtProperties props;
    private final Clock clock;
    private final String dummyHash;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserAccountRepository users, MembershipRepository memberships, RoleRepository roles,
                       CompanyRepository companies, RefreshTokenRepository refreshTokens,
                       PasswordEncoder encoder, JwtService jwt, JwtProperties props, Clock clock) {
        this.users = users;
        this.memberships = memberships;
        this.roles = roles;
        this.companies = companies;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jwt = jwt;
        this.props = props;
        this.clock = clock;
        this.dummyHash = encoder.encode("contrasena-de-relleno");
    }

    // noRollbackFor: el contador de intentos fallidos debe quedar guardado aunque se lance la excepción.
    @Transactional(noRollbackFor = AuthException.class)
    public TokenResponse login(LoginRequest request) {
        Instant now = clock.instant();
        UserAccount user = users.findByEmailIgnoreCase(request.email().trim()).orElse(null);
        if (user == null) {
            encoder.matches(request.password(), dummyHash); // iguala el tiempo de respuesta
            throw AuthException.invalidCredentials();
        }
        boolean locked = user.getLockedUntil() != null && user.getLockedUntil().isAfter(now);
        if (user.getStatus() != UserStatus.ACTIVE || locked) {
            encoder.matches(request.password(), dummyHash);
            throw AuthException.invalidCredentials();
        }
        if (!encoder.matches(request.password(), user.getPasswordHash())) {
            registerFailure(user, now);
            throw AuthException.invalidCredentials();
        }
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        return issueTokens(user, resolveTenant(user, request.companyId()), now);
    }

    @Transactional(noRollbackFor = AuthException.class)
    public TokenResponse refresh(String rawToken) {
        Instant now = clock.instant();
        RefreshToken stored = refreshTokens.findByTokenHash(hash(rawToken))
                .orElseThrow(AuthException::invalidRefresh);
        if (stored.getRevokedAt() != null) {
            // Un token ya usado o cerrado reapareció: se asume robo y se cierran todas las sesiones.
            refreshTokens.revokeAllActiveByUserId(stored.getUserId(), now);
            throw AuthException.invalidRefresh();
        }
        if (!stored.getExpiresAt().isAfter(now)) {
            throw AuthException.invalidRefresh();
        }
        UserAccount user = users.findById(stored.getUserId())
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(AuthException::invalidRefresh);
        if (!user.isPlatformAdmin() && stored.getCompanyId() == null) {
            throw AuthException.invalidRefresh();
        }
        stored.revoke(now);
        return issueTokens(user, resolveTenant(user, stored.getCompanyId()), now);
    }

    @Transactional
    public void logout(String rawToken) {
        Instant now = clock.instant();
        refreshTokens.findByTokenHash(hash(rawToken)).ifPresent(token -> token.revoke(now));
    }

    @Transactional(noRollbackFor = AuthException.class)
    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        Instant now = clock.instant();
        UserAccount user = users.findById(userId)
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(AuthException::invalidCredentials);
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            throw AuthException.invalidCredentials();
        }
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            registerFailure(user, now);
            throw new AuthException(HttpStatus.BAD_REQUEST, "La contraseña actual no es correcta");
        }
        if (encoder.matches(newPassword, user.getPasswordHash())) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "La nueva contraseña debe ser distinta de la actual");
        }
        user.setPasswordHash(encoder.encode(newPassword));
        user.setFailedLoginAttempts(0);
        refreshTokens.revokeAllActiveByUserId(userId, now); // cierra todas las sesiones
    }

    private void registerFailure(UserAccount user, Instant now) {
        int attempts = user.getFailedLoginAttempts() + 1;
        if (attempts >= MAX_FAILED_ATTEMPTS) {
            user.setLockedUntil(now.plus(LOCK_DURATION));
            attempts = 0;
        }
        user.setFailedLoginAttempts(attempts);
    }

    /** La empresa sale de las membresías reales del usuario, nunca de lo que diga el cliente. */
    private TenantContext resolveTenant(UserAccount user, UUID requestedCompanyId) {
        if (user.isPlatformAdmin()) {
            return new TenantContext(null, List.of());
        }
        List<Membership> active = memberships.findByUserIdAndStatus(user.getId(), ActiveStatus.ACTIVE);
        Map<UUID, Company> activeCompanies = companies
                .findAllById(active.stream().map(Membership::getCompanyId).distinct().toList())
                .stream()
                .filter(c -> c.getStatus() == ActiveStatus.ACTIVE)
                .collect(Collectors.toMap(Company::getId, Function.identity()));
        List<Membership> usable = active.stream()
                .filter(m -> activeCompanies.containsKey(m.getCompanyId()))
                .toList();
        Set<UUID> companyIds = usable.stream()
                .map(Membership::getCompanyId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (companyIds.isEmpty()) {
            throw AuthException.noCompany();
        }
        UUID chosen;
        if (requestedCompanyId != null) {
            if (!companyIds.contains(requestedCompanyId)) {
                throw AuthException.companyNotAllowed();
            }
            chosen = requestedCompanyId;
        } else if (companyIds.size() == 1) {
            chosen = companyIds.iterator().next();
        } else {
            throw new CompanySelectionRequiredException(companyIds.stream()
                    .map(id -> new CompanyOption(id, activeCompanies.get(id).getName()))
                    .toList());
        }
        Set<UUID> roleIds = usable.stream()
                .filter(m -> m.getCompanyId().equals(chosen))
                .map(Membership::getRoleId)
                .collect(Collectors.toSet());
        List<String> roleCodes = roles.findAllById(roleIds).stream().map(Role::getCode).sorted().toList();
        return new TenantContext(chosen, roleCodes);
    }

    private TokenResponse issueTokens(UserAccount user, TenantContext tenant, Instant now) {
        JwtService.IssuedToken access = jwt.issueAccessToken(
                user.getId(), user.getEmail(), user.isPlatformAdmin(), tenant.companyId(), tenant.roles());
        String refresh = newOpaqueToken();
        refreshTokens.save(new RefreshToken(
                user.getId(), tenant.companyId(), hash(refresh), now.plus(props.refreshTokenTtl())));
        return new TokenResponse(access.value(), refresh, "Bearer", props.accessTokenTtl().toSeconds());
    }

    private String newOpaqueToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    private record TenantContext(UUID companyId, List<String> roles) {
    }
}