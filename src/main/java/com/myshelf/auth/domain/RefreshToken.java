package com.myshelf.auth.domain;

import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
@AllArgsConstructor
public class RefreshToken {
  private final UUID id;
  private final AuthSession authSession;
  private final String tokenHash;
  private final Instant createdAt;
  private Instant usedAt;

  public void use(Instant now) {
    if (this.usedAt == null) {
      this.usedAt = now;
    }
  }
}
