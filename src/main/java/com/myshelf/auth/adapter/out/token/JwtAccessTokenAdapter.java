package com.myshelf.auth.adapter.out.token;

import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.port.out.AccessTokenIssuerPort;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class JwtAccessTokenAdapter implements AccessTokenIssuerPort {
  private final JwtEncoder jwtEncoder;
  private final JwtProperties jwtProperties;
  private final Clock clock;

  @Override
  public IssuedAccessToken issue(UUID userId) {
    Instant now = clock.instant();

    JwtClaimsSet jwtClaimsSet =
        JwtClaimsSet.builder()
            .subject(userId.toString())
            .issuedAt(now)
            .expiresAt(now.plus(jwtProperties.accessTokenExpiration()))
            .build();

    Jwt jwt = jwtEncoder.encode(JwtEncoderParameters.from(jwtClaimsSet));

    return new IssuedAccessToken(jwt.getTokenValue(), jwt.getExpiresAt());
  }
}
