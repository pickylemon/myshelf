package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import java.util.Optional;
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
        authSessionJpaRepository.getReferenceById(refreshToken.getAuthSession().getId());
    RefreshTokenEntity refreshTokenEntity = RefreshTokenEntity.from(refreshToken, authSession);
    refreshTokenJpaRepository.save(refreshTokenEntity);
  }

  @Override
  public Optional<AuthSession> findSessionByTokenHash(String tokenHash) {
    return refreshTokenJpaRepository
        .findWithSessionByTokenHash(tokenHash)
        .map(token -> AuthSessionEntity.toDomain(token.getAuthSession()));
  }

  @Override
  public Optional<RefreshToken> findByTokenHash(String tokenHash, AuthSession authSession) {
    return refreshTokenJpaRepository
        .findByTokenHash(tokenHash)
        .map(refreshToken -> RefreshTokenEntity.toDomain(refreshToken, authSession));
  }

  @Override
  public boolean updateUsedAt(RefreshToken refreshToken) {
    int result =
        refreshTokenJpaRepository.useIfActive(refreshToken.getId(), refreshToken.getUsedAt());
    return result == 1;
  }
}
