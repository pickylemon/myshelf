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
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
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
    // 1. 인증 포트에 사용자 조회와 비밀번호 검증을 맡긴다.
    AuthenticatedUser user =
        authenticationPort.authenticate(loginCommand.email(), loginCommand.password());

    // 2. AccessToken 발급
    IssuedAccessToken accessToken = accessTokenIssuerPort.issue(user.userId());

    // 3. 인증 세션 생성 및 저장
    Instant now = clock.instant();
    Instant sessionExpiresAt = now.plus(authSessionProperties.expiration());

    AuthSession authSession =
        new AuthSession(UUID.randomUUID(), user.userId(), now, sessionExpiresAt, null);

    authSessionPersistencePort.save(authSession);

    // 4. Refresh Token 생성 및 해싱, 저장
    IssuedRefreshToken issuedRefreshToken = refreshTokenPort.issue();

    RefreshToken refreshToken =
        new RefreshToken(
            UUID.randomUUID(), authSession.getId(), issuedRefreshToken.tokenHash(), now, null);

    refreshTokenPersistencePort.save(refreshToken);

    // 6. LoginResult 반환
    return new LoginResult(accessToken, issuedRefreshToken.token(), sessionExpiresAt);
  }

  @Override
  @Transactional
  public void logout(String refreshToken) {
    // 1. refreshToken으로 해싱
    String hashed = refreshTokenPort.hash(refreshToken);
    // 2. tokenHash로 authSession 찾기
    Optional<AuthSession> foundSession = refreshTokenPersistencePort.findByTokenHash(hashed);
    // 2-1. 세션을 못찾으면 정상 종료(컨트롤러에서 쿠키 삭제 진행하도록)
    if (foundSession.isEmpty()) return;
    // 3. 세션을 폐기하고 DB에 최초 폐기 시각을 기록한다.
    AuthSession authSession = foundSession.get();
    authSession.revoke(clock.instant());
    authSessionPersistencePort.updateRevokedAt(authSession);
  }

  @Override
  @Transactional
  public RefreshResult refresh(String refreshToken) {
    // 1. refreshToken hash
    String hashed = refreshTokenPort.hash(refreshToken);
    // 2. authSession 찾기
    Optional<AuthSession> foundSession = refreshTokenPersistencePort.findByTokenHash(hashed);

    // TODO 토큰과 세션을 함께 조회하고 토큰 사용 여부와 세션 만료·폐기 여부를 검증한다.
    // TODO 기존 토큰 사용 처리와 새 토큰 발급을 한 트랜잭션으로 구현한다.
    throw new UnsupportedOperationException("Refresh token rotation is not implemented yet");
  }
}
