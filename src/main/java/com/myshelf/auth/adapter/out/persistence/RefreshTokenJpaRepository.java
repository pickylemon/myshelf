package com.myshelf.auth.adapter.out.persistence;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenJpaRepository extends JpaRepository<RefreshTokenEntity, UUID> {
  @Query(
      """
    SELECT r FROM RefreshTokenEntity r
    JOIN FETCH r.authSession
    WHERE r.tokenHash = :tokenHash
    """)
  Optional<RefreshTokenEntity> findWithSessionByTokenHash(@Param("tokenHash") String tokenHash);

  Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

  @Modifying
  @Query(
      """
    UPDATE RefreshTokenEntity r
    SET r.usedAt = :usedAt
    WHERE r.id = :id
    AND r.usedAt IS NULL
    AND r.authSession.expiresAt > :usedAt
    AND r.authSession.revokedAt IS NULL
    """)
  int useIfActive(@Param("id") UUID tokenId, @Param("usedAt") Instant usedAt);
}
