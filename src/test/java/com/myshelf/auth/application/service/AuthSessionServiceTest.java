package com.myshelf.auth.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.model.IssuedRefreshToken;
import com.myshelf.auth.application.model.RefreshResult;
import com.myshelf.auth.application.port.out.AccessTokenIssuerPort;
import com.myshelf.auth.application.port.out.AuthSessionPersistencePort;
import com.myshelf.auth.application.port.out.AuthenticationPort;
import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.application.port.out.RefreshTokenPort;
import com.myshelf.auth.config.AuthSessionProperties;
import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthSessionServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
  private static final String TOKEN_VALUE = "current-refresh-token";
  private static final String TOKEN_HASH = "current-refresh-token-hash";

  @Mock AuthenticationPort authenticationPort;
  @Mock AccessTokenIssuerPort accessTokenIssuerPort;
  @Mock RefreshTokenPort refreshTokenPort;
  @Mock AuthSessionPersistencePort authSessionPersistencePort;
  @Mock RefreshTokenPersistencePort refreshTokenPersistencePort;

  private AuthService authService;

  @BeforeEach
  void setUp() {
    authService =
        new AuthService(
            authenticationPort,
            accessTokenIssuerPort,
            refreshTokenPort,
            authSessionPersistencePort,
            refreshTokenPersistencePort,
            new AuthSessionProperties(Duration.ofDays(7)),
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void 갱신할_세션이_없으면_토큰을_조회하거나_발급하지_않는다() {
    when(refreshTokenPort.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);
    when(authSessionPersistencePort.findByTokenHashForUpdate(TOKEN_HASH))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> authService.refresh(TOKEN_VALUE))
        .isInstanceOfSatisfying(
            AuthException.class,
            ex ->
                assertThat(ex.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED));

    verifyNoInteractions(refreshTokenPersistencePort, accessTokenIssuerPort);
    verify(refreshTokenPort, never()).issue();
  }

  @Test
  void 세션이_만료되면_기존_토큰을_소비하거나_새_토큰을_발급하지_않는다() {
    AuthSession session = sessionExpiringAt(NOW);
    givenRefreshToken(session);

    assertThatThrownBy(() -> authService.refresh(TOKEN_VALUE))
        .isInstanceOfSatisfying(
            AuthException.class,
            ex ->
                assertThat(ex.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED));

    verify(refreshTokenPersistencePort, never()).updateUsedAt(any());
    verify(refreshTokenPersistencePort, never()).save(any());
    verify(refreshTokenPort, never()).issue();
    verifyNoInteractions(accessTokenIssuerPort);
  }

  @Test
  void 토큰_소비에_실패하면_새_토큰을_발급하거나_저장하지_않는다() {
    RefreshToken token = givenRefreshToken(sessionExpiringAt(NOW.plusSeconds(600)));
    when(refreshTokenPersistencePort.updateUsedAt(token)).thenReturn(false);

    assertThatThrownBy(() -> authService.refresh(TOKEN_VALUE))
        .isInstanceOfSatisfying(
            AuthException.class,
            ex ->
                assertThat(ex.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED));

    assertThat(token.getUsedAt()).isEqualTo(NOW);
    verify(refreshTokenPersistencePort, never()).save(any());
    verify(refreshTokenPort, never()).issue();
    verifyNoInteractions(accessTokenIssuerPort);
  }

  @Test
  void 로그아웃할_세션이_없으면_폐기를_시도하지_않는다() {
    when(refreshTokenPort.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);
    when(refreshTokenPersistencePort.findSessionByTokenHash(TOKEN_HASH))
        .thenReturn(Optional.empty());

    authService.logout(TOKEN_VALUE);

    verifyNoInteractions(authSessionPersistencePort);
  }

  @Test
  void 유효한_토큰을_소비한_뒤_같은_세션에_새_토큰을_저장한다() {
    Instant sessionExpiresAt = NOW.plus(Duration.ofHours(2));
    AuthSession session = sessionExpiringAt(sessionExpiresAt);
    RefreshToken currentToken = givenRefreshToken(session);
    IssuedRefreshToken issuedRefreshToken =
        new IssuedRefreshToken("new-refresh-token", "new-refresh-token-hash");
    IssuedAccessToken issuedAccessToken =
        new IssuedAccessToken("new-access-token", NOW.plus(Duration.ofMinutes(15)));
    when(refreshTokenPersistencePort.updateUsedAt(currentToken)).thenReturn(true);
    when(refreshTokenPort.issue()).thenReturn(issuedRefreshToken);
    when(accessTokenIssuerPort.issue(session.getUserId())).thenReturn(issuedAccessToken);

    RefreshResult result = authService.refresh(TOKEN_VALUE);

    ArgumentCaptor<RefreshToken> savedToken = ArgumentCaptor.forClass(RefreshToken.class);
    InOrder order =
        inOrder(
            authSessionPersistencePort,
            refreshTokenPersistencePort,
            refreshTokenPort,
            accessTokenIssuerPort);
    order.verify(authSessionPersistencePort).findByTokenHashForUpdate(TOKEN_HASH);
    order.verify(refreshTokenPersistencePort).findByTokenHash(TOKEN_HASH, session);
    order.verify(refreshTokenPersistencePort).updateUsedAt(currentToken);
    order.verify(refreshTokenPort).issue();
    order.verify(refreshTokenPersistencePort).save(savedToken.capture());
    order.verify(accessTokenIssuerPort).issue(session.getUserId());

    assertThat(currentToken.getUsedAt()).isEqualTo(NOW);
    assertThat(savedToken.getValue().getId()).isNotEqualTo(currentToken.getId());
    assertThat(savedToken.getValue().getAuthSession()).isSameAs(session);
    assertThat(savedToken.getValue().getTokenHash()).isEqualTo(issuedRefreshToken.tokenHash());
    assertThat(savedToken.getValue().getUsedAt()).isNull();
    assertThat(result.accessToken()).isEqualTo(issuedAccessToken);
    assertThat(result.refreshToken()).isEqualTo(issuedRefreshToken.token());
    assertThat(result.sessionExpiresAt()).isEqualTo(sessionExpiresAt);
  }

  private RefreshToken givenRefreshToken(AuthSession session) {
    RefreshToken token =
        new RefreshToken(UUID.randomUUID(), session, TOKEN_HASH, NOW.minusSeconds(60));
    when(refreshTokenPort.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);
    when(authSessionPersistencePort.findByTokenHashForUpdate(TOKEN_HASH))
        .thenReturn(Optional.of(session));
    when(refreshTokenPersistencePort.findByTokenHash(TOKEN_HASH, session))
        .thenReturn(Optional.of(token));
    return token;
  }

  private AuthSession sessionExpiringAt(Instant expiresAt) {
    return new AuthSession(UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(60), expiresAt);
  }
}
