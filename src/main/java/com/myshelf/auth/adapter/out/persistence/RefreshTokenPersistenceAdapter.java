package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.application.port.out.RefreshTokenPersistencePort;
import com.myshelf.auth.domain.RefreshToken;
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
}
