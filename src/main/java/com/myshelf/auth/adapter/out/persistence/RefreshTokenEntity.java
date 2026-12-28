package com.myshelf.auth.adapter.out.persistence;

import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class RefreshTokenEntity {
  @Id private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "auth_session_id", nullable = false)
  private AuthSessionEntity authSession;

  @Column(name = "token_hash", nullable = false, updatable = false)
  private String tokenHash;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "used_at")
  private Instant usedAt;

  public static RefreshTokenEntity from(RefreshToken token, AuthSessionEntity authSessionEntity) {
    return new RefreshTokenEntity(
        token.getId(),
        authSessionEntity,
        token.getTokenHash(),
        token.getCreatedAt(),
        token.getUsedAt());
  }

  public static RefreshToken toDomain(RefreshTokenEntity token, AuthSession authSession) {
    return new RefreshToken(
        token.getId(), authSession, token.getTokenHash(), token.getCreatedAt(), token.getUsedAt());
  }
}
