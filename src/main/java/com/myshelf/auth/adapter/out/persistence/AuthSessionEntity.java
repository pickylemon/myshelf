package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.domain.AuthSession;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "auth_sessions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class AuthSessionEntity {
  @Id private UUID id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "expires_at", nullable = false, updatable = false)
  private Instant expiresAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  public static AuthSessionEntity from(AuthSession session) {
    return new AuthSessionEntity(
        session.getId(),
        session.getUserId(),
        session.getCreatedAt(),
        session.getExpiresAt(),
        session.getRevokedAt());
  }

  public static AuthSession toDomain(AuthSessionEntity authSession) {
    return new AuthSession(
        authSession.getId(),
        authSession.getUserId(),
        authSession.getCreatedAt(),
        authSession.getExpiresAt(),
        authSession.getRevokedAt());
  }
}
