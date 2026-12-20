package com.myshelf.auth.application.port.out;

import com.myshelf.auth.domain.AuthSession;
import java.util.Optional;

public interface AuthSessionPersistencePort {
  void save(AuthSession authSession);

  void updateRevokedAt(AuthSession foundSession);

  Optional<AuthSession> findByTokenHashForUpdate(String tokenHash);
}
