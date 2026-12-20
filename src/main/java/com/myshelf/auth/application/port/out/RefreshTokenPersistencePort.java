package com.myshelf.auth.application.port.out;

import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import java.util.Optional;

public interface RefreshTokenPersistencePort {
  void save(RefreshToken refreshToken);

  Optional<AuthSession> findSessionByTokenHash(String tokenHash);

  Optional<RefreshToken> findByTokenHash(String tokenHash, AuthSession authSession);

  boolean updateUsedAt(RefreshToken refreshToken);
}
