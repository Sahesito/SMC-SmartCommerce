package com.smartcommerce.identity.auth;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.smartcommerce.identity.access.Membership;
import com.smartcommerce.identity.access.MembershipRepository;
import com.smartcommerce.identity.access.Role;
import com.smartcommerce.identity.access.RoleRepository;
import com.smartcommerce.identity.access.UserAccount;
import com.smartcommerce.identity.access.UserAccountRepository;
import com.smartcommerce.identity.common.ActiveStatus;
import com.smartcommerce.identity.organization.Company;
import com.smartcommerce.identity.organization.CompanyRepository;
import com.smartcommerce.identity.security.JwtProperties;
import com.smartcommerce.identity.security.JwtService;
import com.smartcommerce.identity.security.RsaKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String EMAIL = "ana@empresa.com";
    private static final String PASSWORD = "Correcta12345";

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    private AuthService service;
    private UserAccount user;

    @BeforeEach
    void setUp() throws Exception {
        KeyPair pair = RsaKeys.generate();
        RSAKey rsaKey = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey(pair.getPrivate())
                .keyIDFromThumbprint()
                .build();
        JwtProperties props = new JwtProperties(
                "https://identity.smartcommerce.local", Duration.ofMinutes(15), Duration.ofDays(7), null, null);
        Clock clock = Clock.systemUTC();
        JwtService jwt = new JwtService(
                new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey))), rsaKey, props, clock);
        service = new AuthService(users, memberships, roles, companies, refreshTokens, encoder, jwt, props, clock);

        user = new UserAccount(EMAIL, encoder.encode(PASSWORD), "Ana");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
    }

    @Test
    void loginConUnaEmpresaEmiteTokensYGuardaSoloElHash() {
        Company company = company("Tienda Sol");
        Role role = role("STORE_MANAGER");
        when(memberships.findByUserIdAndStatus(user.getId(), ActiveStatus.ACTIVE))
                .thenReturn(List.of(new Membership(user.getId(), company.getId(), null, role.getId())));
        when(companies.findAllById(any())).thenReturn(List.of(company));
        when(roles.findAllById(any())).thenReturn(List.of(role));

        TokenResponse response = service.login(new LoginRequest(EMAIL, PASSWORD, null));

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isNotEqualTo(response.refreshToken()).hasSize(64);
        assertThat(saved.getValue().getCompanyId()).isEqualTo(company.getId());
    }

    @Test
    void conVariasEmpresasSinIndicarCompanyIdPideSeleccionar() {
        Company a = company("Empresa A");
        Company b = company("Empresa B");
        Role role = role("CASHIER");
        when(memberships.findByUserIdAndStatus(user.getId(), ActiveStatus.ACTIVE)).thenReturn(List.of(
                new Membership(user.getId(), a.getId(), null, role.getId()),
                new Membership(user.getId(), b.getId(), null, role.getId())));
        when(companies.findAllById(any())).thenReturn(List.of(a, b));

        assertThatThrownBy(() -> service.login(new LoginRequest(EMAIL, PASSWORD, null)))
                .isInstanceOf(CompanySelectionRequiredException.class);
    }

    @Test
    void rechazaUnaEmpresaDondeElUsuarioNoTieneMembresia() {
        Company propia = company("Empresa propia");
        Role role = role("CASHIER");
        when(memberships.findByUserIdAndStatus(user.getId(), ActiveStatus.ACTIVE))
                .thenReturn(List.of(new Membership(user.getId(), propia.getId(), null, role.getId())));
        when(companies.findAllById(any())).thenReturn(List.of(propia));

        assertThatThrownBy(() -> service.login(new LoginRequest(EMAIL, PASSWORD, UUID.randomUUID())))
                .isInstanceOfSatisfying(AuthException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void bloqueaLaCuentaTrasCincoFallosYRechazaLaClaveCorrectaDuranteElBloqueo() {
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.login(new LoginRequest(EMAIL, "incorrecta", null)))
                    .isInstanceOf(AuthException.class);
        }
        assertThat(user.getLockedUntil()).isNotNull();

        assertThatThrownBy(() -> service.login(new LoginRequest(EMAIL, PASSWORD, null)))
                .isInstanceOf(AuthException.class);
    }

    @Test
    void reutilizarUnRefreshTokenRevocadoCierraTodasLasSesionesDelUsuario() {
        RefreshToken revoked = new RefreshToken(
                user.getId(), UUID.randomUUID(), "hash", Instant.now().plus(Duration.ofDays(1)));
        revoked.revoke(Instant.now());
        when(refreshTokens.findByTokenHash(any())).thenReturn(Optional.of(revoked));

        assertThatThrownBy(() -> service.refresh("token-cualquiera")).isInstanceOf(AuthException.class);
        verify(refreshTokens).revokeAllActiveByUserId(eq(user.getId()), any());
    }

    private static Company company(String name) {
        Company company = new Company(name, null);
        ReflectionTestUtils.setField(company, "id", UUID.randomUUID());
        return company;
    }

    private static Role role(String code) {
        Role role = BeanUtils.instantiateClass(Role.class);
        ReflectionTestUtils.setField(role, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(role, "code", code);
        return role;
    }
}