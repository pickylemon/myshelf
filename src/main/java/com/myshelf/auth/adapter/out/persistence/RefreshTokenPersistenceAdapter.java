package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class RefreshTokenPersistenceAdapter implements RefreshTokenPersistencePort {
  private final RefreshTokenJpaRepository refreshTokenJpaRepository;
  private final AuthSessionJpaRepository authSessionJpaRepository;

  @Override
  public void save(RefreshToken refreshToken) {
    AuthSessionEntity authSession =
        authSessionJpaRepository.getReferenceById(refreshToken.getAuthSessionId());
    RefreshTokenEntity refreshTokenEntity = RefreshTokenEntity.from(refreshToken, authSession);
    refreshTokenJpaRepository.save(refreshTokenEntity);
  }

  @Override
  public AuthSession findByTokenHash(String tokenHash) {
    RefreshTokenEntity foundToken =
        refreshTokenJpaRepository
            .findByTokenHash(tokenHash)
            .orElseThrow(() -> new AuthException(AuthErrorCode.NOT_FOUND_AUTH_SESSION));
    return AuthSessionEntity.toDomain(foundToken.getAuthSession());
  }
}
