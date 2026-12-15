package com.myshelf.auth.application.port.out;

import com.myshelf.auth.domain.AuthSession;

public interface AuthSessionPersistencePort {
  void save(AuthSession authSession);

  void updateRevokedAt(AuthSession foundSession);
}
