package com.myshelf.auth.application.port.out;

import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;

public interface RefreshTokenPersistencePort {
  void save(RefreshToken refreshToken);

  AuthSession findByTokenHash(String tokenHash);
}
