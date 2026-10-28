package com.smartcommerce.identity.security;

import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class JwtService {

    private final JwtEncoder encoder;
    private final RSAKey rsaKey;
    private final JwtProperties props;
    private final Clock clock;

    public JwtService(JwtEncoder encoder, RSAKey rsaKey, JwtProperties props, Clock clock) {
        this.encoder = encoder;
        this.rsaKey = rsaKey;
        this.props = props;
        this.clock = clock;
    }

    /**
     * Emite un access token. companyId es el tenant con el que se opera; es null
     * para el administrador de la plataforma, que no pertenece a una empresa.
     */
    public IssuedToken issueAccessToken(UUID userId, String email, boolean platformAdmin,
                                        UUID companyId, List<String> roles) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(props.accessTokenTtl());

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("email", email)
                .claim("platform_admin", platformAdmin)
                .claim("roles", roles);
        if (companyId != null) {
            claims.claim("tenant_id", companyId.toString());
        }

        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(rsaKey.getKeyID())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        return new IssuedToken(token, expiresAt);
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}