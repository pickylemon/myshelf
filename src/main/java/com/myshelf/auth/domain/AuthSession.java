package com.myshelf.auth.domain;

import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
@AllArgsConstructor
public class AuthSession {
  private final UUID id;
  private final UUID userId;
  private final Instant createdAt;
  private final Instant expiresAt;
  private Instant revokedAt; // null이면 명시적으로 폐기하지 않은 상태

  public void revoke(Instant instant) {
    if (this.revokedAt == null) {
      this.revokedAt = instant;
    }
  }

  public boolean isValid(Instant now) {
    return now.isBefore(this.expiresAt) && revokedAt == null;
  }
}
