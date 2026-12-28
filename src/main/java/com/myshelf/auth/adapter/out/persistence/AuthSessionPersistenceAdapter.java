package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.application.port.out.AuthSessionPersistencePort;
import com.myshelf.auth.domain.AuthSession;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AuthSessionPersistenceAdapter implements AuthSessionPersistencePort {
  private final AuthSessionJpaRepository authSessionJpaRepository;

  @Override
  public void save(AuthSession authSession) {
    AuthSessionEntity authSessionEntity = AuthSessionEntity.from(authSession);
    authSessionJpaRepository.save(authSessionEntity);
  }

  @Override
  public void updateRevokedAt(AuthSession authSession) {
    authSessionJpaRepository.revokeIfActive(authSession.getId(), authSession.getRevokedAt());
  }

  @Override
  public Optional<AuthSession> findByTokenHashForUpdate(String tokenHash) {
    return authSessionJpaRepository
        .findByTokenHashForUpdate(tokenHash)
        .map(AuthSessionEntity::toDomain);
  }
}
