package com.myshelf.auth.application.service;

import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.model.IssuedRefreshToken;
import com.myshelf.auth.application.model.LoginResult;
import com.myshelf.auth.application.model.RefreshResult;
import com.myshelf.auth.application.port.in.LoginCommand;
import com.myshelf.auth.application.port.in.LoginUseCase;
import com.myshelf.auth.application.port.in.LogoutUseCase;
import com.myshelf.auth.application.port.in.RefreshUseCase;
import com.myshelf.auth.application.port.out.AccessTokenIssuerPort;
import com.myshelf.auth.application.port.out.AuthSessionPersistencePort;
import com.myshelf.auth.application.port.out.AuthenticatedUser;
import com.myshelf.auth.application.port.out.AuthenticationPort;
import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.application.port.out.RefreshTokenPort;
import com.myshelf.auth.config.AuthSessionProperties;
import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import com.myshelf.global.util.UuidGenerator;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService implements LoginUseCase, LogoutUseCase, RefreshUseCase {
  private final AuthenticationPort authenticationPort;
  private final AccessTokenIssuerPort accessTokenIssuerPort;
  private final RefreshTokenPort refreshTokenPort;
  private final AuthSessionPersistencePort authSessionPersistencePort;
  private final RefreshTokenPersistencePort refreshTokenPersistencePort;
  private final AuthSessionProperties authSessionProperties;
  private final Clock clock;

  @Override
  @Transactional
  public LoginResult login(LoginCommand loginCommand) {
    // 1. 이메일과 비밀번호로 사용자 인증
    AuthenticatedUser user =
        authenticationPort.authenticate(loginCommand.email(), loginCommand.password());
    // 2. Access Token 발급
    IssuedAccessToken accessToken = accessTokenIssuerPort.issue(user.userId());
    // 3. 만료 시각을 정하고 인증 세션 저장
    Instant now = clock.instant();
    Instant sessionExpiresAt = now.plus(authSessionProperties.expiration());

    AuthSession authSession =
        new AuthSession(UuidGenerator.generate(), user.userId(), now, sessionExpiresAt, null);

    authSessionPersistencePort.save(authSession);

    // 4. 첫 Refresh Token을 발급하고 해시 저장
    IssuedRefreshToken issuedRefreshToken = refreshTokenPort.issue();
    RefreshToken refreshToken =
        new RefreshToken(
            UuidGenerator.generate(), authSession, issuedRefreshToken.tokenHash(), now, null);

    refreshTokenPersistencePort.save(refreshToken);
    // 5. 발급한 토큰과 세션 만료 시각 반환
    return new LoginResult(accessToken, issuedRefreshToken.token(), sessionExpiresAt);
  }

  @Override
  @Transactional
  public void logout(String refreshToken) {
    // 1. 요청의 Refresh Token 해싱
    String hashed = refreshTokenPort.hash(refreshToken);
    // 2. 토큰 해시로 인증 세션 조회
    Optional<AuthSession> foundSession = refreshTokenPersistencePort.findSessionByTokenHash(hashed);
    // 3. 세션이 없으면 정상 종료해 컨트롤러에서 쿠키 삭제
    if (foundSession.isEmpty()) return;
    // 4. 인증 세션의 최초 폐기 시각 기록
    AuthSession authSession = foundSession.get();
    authSession.revoke(clock.instant());
    authSessionPersistencePort.updateRevokedAt(authSession);
  }

  @Override
  @Transactional
  public RefreshResult refresh(String tokenValue) {
    // 1. 요청의 Refresh Token 해싱
    String hashed = refreshTokenPort.hash(tokenValue);
    // 2. 인증 세션을 잠근 뒤 기존 Refresh Token 조회
    AuthSession authSession =
        authSessionPersistencePort
            .findByTokenHashForUpdate(hashed)
            .orElseThrow(() -> new AuthException(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED));
    RefreshToken currentToken =
        refreshTokenPersistencePort
            .findByTokenHash(hashed, authSession)
            .orElseThrow(() -> new AuthException(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED));

    // 3. 토큰의 사용 여부와 세션의 만료·폐기 여부 확인
    Instant now = clock.instant();
    if (currentToken.getUsedAt() != null || !authSession.isValid(now)) {
      throw new AuthException(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED);
    }

    // 4. 미사용 토큰에만 사용 시각 기록
    currentToken.use(clock.instant());
    if (!refreshTokenPersistencePort.updateUsedAt(currentToken)) {
      throw new AuthException(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED);
    }

    // 5. 새 Refresh Token을 발급하고 같은 세션에 해시 저장
    IssuedRefreshToken newlyRefreshed = refreshTokenPort.issue();
    RefreshToken newRefreshToken =
        new RefreshToken(
            UuidGenerator.generate(), authSession, newlyRefreshed.tokenHash(), clock.instant());
    refreshTokenPersistencePort.save(newRefreshToken);

    // 6. 새 Access Token 발급
    IssuedAccessToken accessToken = accessTokenIssuerPort.issue(authSession.getUserId());

    // 7. 새 토큰과 기존 세션의 만료 시각 반환
    return new RefreshResult(accessToken, newlyRefreshed.token(), authSession.getExpiresAt());
  }
}
