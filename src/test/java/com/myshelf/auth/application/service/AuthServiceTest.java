package com.myshelf.auth.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.model.IssuedRefreshToken;
import com.myshelf.auth.application.model.LoginResult;
import com.myshelf.auth.application.port.in.LoginCommand;
import com.myshelf.auth.application.port.out.AccessTokenIssuerPort;
import com.myshelf.auth.application.port.out.AuthSessionPersistencePort;
import com.myshelf.auth.application.port.out.AuthenticatedUser;
import com.myshelf.auth.application.port.out.AuthenticationPort;
import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.application.port.out.RefreshTokenPort;
import com.myshelf.auth.config.AuthSessionProperties;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 인증 성공 시 토큰 발급과 인증 실패 시 예외 전파를 검증한다. */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
  private static final Duration SESSION_TTL = Duration.ofDays(7);

  @Mock AuthenticationPort authenticationPort;
  @Mock AccessTokenIssuerPort accessTokenIssuerPort;
  @Mock RefreshTokenPort refreshTokenPort;
  @Mock AuthSessionPersistencePort authSessionPersistencePort;
  @Mock RefreshTokenPersistencePort refreshTokenPersistencePort;

  AuthService authService;

  @BeforeEach
  void setUp() {
    authService =
        new AuthService(
            authenticationPort,
            accessTokenIssuerPort,
            refreshTokenPort,
            authSessionPersistencePort,
            refreshTokenPersistencePort,
            new AuthSessionProperties(SESSION_TTL),
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void 인증에_성공하면_세션과_토큰을_저장하고_토큰과_세션_만료_시각을_반환한다() {
    // given
    String email = "user@example.com";
    String rawPassword = "raw-password";
    UUID userId = UUID.randomUUID();
    IssuedAccessToken issuedToken =
        new IssuedAccessToken("issued-access-token", NOW.plus(Duration.ofMinutes(15)));
    IssuedRefreshToken issuedRefreshToken =
        new IssuedRefreshToken("refresh-token", "refresh-token-hash");

    when(authenticationPort.authenticate(email, rawPassword))
        .thenReturn(new AuthenticatedUser(userId));
    when(accessTokenIssuerPort.issue(userId)).thenReturn(issuedToken);
    when(refreshTokenPort.issue()).thenReturn(issuedRefreshToken);

    // when
    LoginResult result = authService.login(new LoginCommand(email, rawPassword));

    // then
    assertThat(result.accessToken()).isEqualTo(issuedToken);
    assertThat(result.refreshToken()).isEqualTo(issuedRefreshToken.token());
    assertThat(result.sessionExpiresAt()).isEqualTo(NOW.plus(SESSION_TTL));

    verify(authSessionPersistencePort).save(any());
    verify(refreshTokenPersistencePort).save(any());
    verify(accessTokenIssuerPort).issue(userId);
  }

  @Test
  void 인증에_실패하면_토큰_발급과_저장_없이_인증_예외를_전파한다() {
    // given
    String email = "user@example.com";
    String rawPassword = "wrong-password";

    when(authenticationPort.authenticate(email, rawPassword))
        .thenThrow(new AuthException(AuthErrorCode.INVALID_CREDENTIALS));

    // when + then
    assertThatThrownBy(() -> authService.login(new LoginCommand(email, rawPassword)))
        .isInstanceOfSatisfying(
            AuthException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS));

    // then
    verifyNoInteractions(
        accessTokenIssuerPort,
        refreshTokenPort,
        authSessionPersistencePort,
        refreshTokenPersistencePort);
  }
}
