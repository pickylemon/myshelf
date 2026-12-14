package com.myshelf.auth.application.port.out;

import com.myshelf.auth.application.model.IssuedRefreshToken;

public interface RefreshTokenPort {
  IssuedRefreshToken issue();

  String hash(String token);
}
