package com.myshelf.auth.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuthSessionJpaRepository extends JpaRepository<AuthSessionEntity, UUID> {
  @Modifying
  @Query(
      """
    update AuthSessionEntity a
    set a.revokedAt = :revokedAt
    where a.revokedAt is null
    and a.id = :id
    """)
  void revokeIfActive(@Param("id") UUID sessionId, @Param("revokedAt") Instant revokedAt);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
    select a from AuthSessionEntity a
    where exists (
        select 1 from RefreshTokenEntity r
        where r.authSession = a
        and r.tokenHash = :tokenHash
        )
    """)
  Optional<AuthSessionEntity> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);
}
