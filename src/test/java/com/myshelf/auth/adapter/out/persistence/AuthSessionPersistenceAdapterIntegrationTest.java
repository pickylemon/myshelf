package com.myshelf.auth.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.myshelf.auth.domain.AuthSession;
import com.myshelf.auth.domain.RefreshToken;
import com.myshelf.user.adapter.out.persistence.UserPersistenceAdapter;
import com.myshelf.user.domain.User;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class AuthSessionPersistenceAdapterIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");

  @Autowired AuthSessionPersistenceAdapter authSessionPersistenceAdapter;
  @Autowired RefreshTokenPersistenceAdapter refreshTokenPersistenceAdapter;
  @Autowired RefreshTokenJpaRepository refreshTokenJpaRepository;
  @Autowired UserPersistenceAdapter userPersistenceAdapter;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired PlatformTransactionManager transactionManager;

  private final UUID userId = UUID.randomUUID();

  @AfterEach
  void cleanUp() {
    jdbcTemplate.update("delete from users where id = ?", userId);
  }

  @Test
  void 미사용_토큰은_한_번만_소비되고_최초_사용_시각이_보존된다() {
    RefreshToken token = saveToken(NOW.plusSeconds(600), null);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              AuthSession session =
                  authSessionPersistenceAdapter
                      .findByTokenHashForUpdate(token.getTokenHash())
                      .orElseThrow();
              RefreshToken currentToken =
                  refreshTokenPersistenceAdapter
                      .findByTokenHash(token.getTokenHash(), session)
                      .orElseThrow();
              assertThat(session.getId()).isEqualTo(token.getAuthSession().getId());
              assertThat(currentToken.getAuthSession()).isSameAs(session);

              currentToken.use(NOW);
              assertThat(refreshTokenPersistenceAdapter.updateUsedAt(currentToken)).isTrue();
            });

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status ->
                assertThat(refreshTokenJpaRepository.useIfActive(token.getId(), NOW.plusSeconds(1)))
                    .isZero());

    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isEqualTo(NOW));
  }

  @Test
  void 세션_만료_시각과_같은_시각에는_토큰을_소비할_수_없다() {
    RefreshToken token = saveToken(NOW, null);

    token.use(NOW);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> assertThat(refreshTokenPersistenceAdapter.updateUsedAt(token)).isFalse());

    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isNull());
  }

  @Test
  void 만료_전이라도_폐기된_세션의_토큰은_소비할_수_없다() {
    RefreshToken token = saveToken(NOW.plusSeconds(600), NOW.minusSeconds(1));

    token.use(NOW);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> assertThat(refreshTokenPersistenceAdapter.updateUsedAt(token)).isFalse());

    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isNull());
  }

  @Test
  void 세션_잠금을_보유하는_동안_다른_트랜잭션은_세션을_폐기할_수_없다() {
    RefreshToken token = saveToken(NOW.plusSeconds(600), null);
    AuthSession session = token.getAuthSession();
    session.revoke(NOW);

    TransactionTemplate lockTransaction = new TransactionTemplate(transactionManager);
    TransactionTemplate logoutTransaction = new TransactionTemplate(transactionManager);
    logoutTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    lockTransaction.executeWithoutResult(
        lockStatus -> {
          assertThat(authSessionPersistenceAdapter.findByTokenHashForUpdate(token.getTokenHash()))
              .hasValueSatisfying(locked -> assertThat(locked.getId()).isEqualTo(session.getId()));

          assertThatThrownBy(
                  () ->
                      logoutTransaction.executeWithoutResult(
                          logoutStatus -> {
                            jdbcTemplate.execute("SET LOCAL lock_timeout = '500ms'");
                            authSessionPersistenceAdapter.updateRevokedAt(session);
                          }))
              .rootCause()
              .isInstanceOfSatisfying(
                  SQLException.class,
                  exception -> assertThat(exception.getSQLState()).isEqualTo("55P03"));
        });

    logoutTransaction.executeWithoutResult(
        status -> authSessionPersistenceAdapter.updateRevokedAt(session));

    assertThat(refreshTokenPersistenceAdapter.findSessionByTokenHash(token.getTokenHash()))
        .hasValueSatisfying(
            storedSession -> assertThat(storedSession.getRevokedAt()).isEqualTo(NOW));
  }

  private RefreshToken saveToken(Instant expiresAt, Instant revokedAt) {
    Instant createdAt = NOW.minusSeconds(60);
    AuthSession session =
        new AuthSession(UUID.randomUUID(), userId, createdAt, expiresAt, revokedAt);
    RefreshToken token =
        new RefreshToken(UUID.randomUUID(), session, UUID.randomUUID().toString(), createdAt);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              userPersistenceAdapter.save(
                  new User(
                      userId, "auth-persistence-" + userId + "@example.com", "encoded-password"));
              authSessionPersistenceAdapter.save(session);
              refreshTokenPersistenceAdapter.save(token);
            });
    return token;
  }
}
