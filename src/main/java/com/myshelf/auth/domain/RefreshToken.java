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
  private final UUID authSessionId;
  private final String tokenHash;
  private final Instant createdAt;
  private Instant usedAt;
}
