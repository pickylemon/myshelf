package com.myshelf.auth.application.port.out;

import com.myshelf.auth.domain.RefreshToken;

public interface RefreshTokenPersistencePort {
  void save(RefreshToken refreshToken);
}
