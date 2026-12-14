package com.myshelf.auth.application.port.out;

import com.myshelf.auth.application.model.IssuedAccessToken;
import java.util.UUID;

public interface AccessTokenIssuerPort {
  IssuedAccessToken issue(UUID userId);
}
