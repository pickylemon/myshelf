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

// 서비스의 사전 검증을 거치지 않고 호출해도 PostgreSQL의 조건부 갱신과 행 잠금이
// 정책을 지키는지 확인한다. 서비스가 제공하는 트랜잭션 경계는 테스트에서 직접 구성한다.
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
    // 준비와 검증 구간에서 실제 커밋을 하므로 테스트가 끝나면 사용자를 삭제한다.
    // 세션과 토큰은 외래 키의 ON DELETE CASCADE로 함께 정리된다.
    jdbcTemplate.update("delete from users where id = ?", userId);
  }

  @Test
  void 미사용_토큰은_한_번만_소비되고_최초_사용_시각이_보존된다() {
    // 두 시도 모두 세션 만료 전이므로 재시도를 막는 조건은 기존 사용 기록이어야 한다.
    RefreshToken token = saveToken(NOW.plusSeconds(600), null);

    // 운영의 갱신 경로처럼 세션을 잠근 뒤 토큰을 읽고 소비할 때까지 잠금을 유지한다.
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
              // 해시가 올바른 세션을 가리키고, 토큰이 잠금 조회에서 얻은 세션 인스턴스를
              // 그대로 쓰는지 확인한다. 같은 ID의 객체를 다시 만들어도 두 번째 검증은 실패한다.
              assertThat(session.getId()).isEqualTo(token.getAuthSession().getId());
              assertThat(currentToken.getAuthSession()).isSameAs(session);

              currentToken.use(NOW);
              // 정상 경로에서 어댑터가 DB의 한 행 갱신을 성공으로 전달하는지 확인한다.
              assertThat(refreshTokenPersistenceAdapter.updateUsedAt(currentToken)).isTrue();
            });

    // 최초 소비를 커밋한 뒤 후속 트랜잭션에서 더 늦은 시각으로 같은 행을 갱신해 본다.
    // JpaRepository로 직접 요청해 서비스와 도메인의 중복 소비 방어가 개입하지 않도록 하고,
    // 갱신 건수 0으로 DB의 조건부 UPDATE 자체가 재시도를 차단했는지 확인한다.
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status ->
                assertThat(refreshTokenJpaRepository.useIfActive(token.getId(), NOW.plusSeconds(1)))
                    .isZero());

    // 처음 소비한 시각이 실제로 저장됐고 두 번째 시각으로 덮이지 않았는지 다시 읽는다.
    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isEqualTo(NOW));
  }

  @Test
  void 세션_만료_시각과_같은_시각에는_토큰을_소비할_수_없다() {
    // 미사용 토큰과 미폐기 세션을 사용해 만료 조건만 분리한다. 두 시각을 같게 두면
    // 만료 경계를 잘못 포함하는 조건(expiresAt >= usedAt)도 잡을 수 있다.
    RefreshToken token = saveToken(NOW, null);

    // 서비스가 만료 요청을 미리 걸러도 DB가 이 경계를 지켜야 한다. 소비 시각을
    // 도메인 객체에 넣고 어댑터를 직접 호출해 갱신 실패가 호출자에게 전달되는지 확인한다.
    token.use(NOW);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> assertThat(refreshTokenPersistenceAdapter.updateUsedAt(token)).isFalse());

    // 어댑터의 false와 함께 실제 저장값을 확인해 토큰이 여전히 미사용 상태임을 검증한다.
    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isNull());
  }

  @Test
  void 만료_전이라도_폐기된_세션의_토큰은_소비할_수_없다() {
    // 토큰은 미사용이고 만료까지 시간이 남아 있다. 폐기 여부만으로 소비를 막는지
    // 확인해, 로그아웃으로 폐기된 세션의 토큰이 저장 단계에서 소비되는 일을 방어한다.
    RefreshToken token = saveToken(NOW.plusSeconds(600), NOW.minusSeconds(1));

    // 서비스의 폐기 검사를 거치지 않고 UPDATE 경로로 진입해 어댑터가 거절을 전달하는지 본다.
    token.use(NOW);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> assertThat(refreshTokenPersistenceAdapter.updateUsedAt(token)).isFalse());

    // 실패 응답이 반환된 뒤에도 DB의 사용 시각이 비어 있어야 한다.
    assertThat(refreshTokenJpaRepository.findById(token.getId()))
        .hasValueSatisfying(storedToken -> assertThat(storedToken.getUsedAt()).isNull());
  }

  @Test
  void 세션_잠금을_보유하는_동안_다른_트랜잭션은_세션을_폐기할_수_없다() {
    // DB에는 revoked_at이 NULL인 세션을 저장한다. 이미 폐기된 행이면 UPDATE 조건에서
    // 제외되므로, 잠금 때문에 폐기가 막히는 상황을 검증할 수 없다.
    RefreshToken token = saveToken(NOW.plusSeconds(600), null);
    AuthSession session = token.getAuthSession();

    // revoke()는 객체에만 폐기 시각을 넣는다. 아래 updateRevokedAt()이 그 값을 DB에 쓰려고 시도한다.
    session.revoke(NOW);

    // 같은 테스트 스레드에서 잠금 획득 순서를 고정한다. REQUIRES_NEW로 바깥 트랜잭션을
    // 잠시 중단해도 행 잠금은 유지되므로 안쪽 트랜잭션이 독립적으로 그 잠금과 경합한다.
    TransactionTemplate lockTransaction = new TransactionTemplate(transactionManager);
    TransactionTemplate logoutTransaction = new TransactionTemplate(transactionManager);
    logoutTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    lockTransaction.executeWithoutResult(
        lockStatus -> {
          // 잠근 세션과 폐기하려는 세션의 ID가 일치해야 같은 행에 대한 경합을 검증할 수 있다.
          assertThat(authSessionPersistenceAdapter.findByTokenHashForUpdate(token.getTokenHash()))
              .hasValueSatisfying(locked -> assertThat(locked.getId()).isEqualTo(session.getId()));

          // 바깥 블록이 잠금을 해제할 때까지 안쪽 호출이 계속 기다리지 않도록 제한한다.
          // PostgreSQL의 55P03을 확인해 쿼리 실행 실패의 원인이 행 잠금 대기인지 검증한다.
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

    // 잠금이 풀린 뒤 같은 폐기를 다시 실행하고 커밋된 시각을 확인한다.
    // 앞선 실패가 사라지는 조건이 잠금 해제임을 보여 준다.
    logoutTransaction.executeWithoutResult(
        status -> authSessionPersistenceAdapter.updateRevokedAt(session));

    assertThat(refreshTokenPersistenceAdapter.findSessionByTokenHash(token.getTokenHash()))
        .hasValueSatisfying(
            storedSession -> assertThat(storedSession.getRevokedAt()).isEqualTo(NOW));
  }

  private RefreshToken saveToken(Instant expiresAt, Instant revokedAt) {
    // 같은 기준 시각으로 세션의 상태를 조절한다. 토큰 해시는 조회에 사용할 고유한
    // 테스트 값이면 충분하므로 로그인과 실제 토큰 발급은 준비 과정에서 생략한다.
    Instant createdAt = NOW.minusSeconds(60);
    AuthSession session =
        new AuthSession(UUID.randomUUID(), userId, createdAt, expiresAt, revokedAt);
    RefreshToken token =
        new RefreshToken(UUID.randomUUID(), session, UUID.randomUUID().toString(), createdAt);

    // 외래 키로 연결된 데이터를 함께 저장하고, 이후 독립 트랜잭션에서 읽도록 먼저 커밋한다.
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
