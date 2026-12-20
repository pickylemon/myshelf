# Refresh Token 교체와 로그아웃의 동시성

## 1. 토큰 사용 시각과 세션 폐기 시각

| 필드 | 의미 |
| --- | --- |
| `refresh_tokens.used_at` | 기존 Refresh Token을 갱신에 사용한 시각 |
| `auth_sessions.revoked_at` | 로그인 세션을 폐기한 시각 |
| `auth_sessions.expires_at` | 최초 로그인 때 정한 세션 만료 시각 |

갱신은 기존 토큰을 소비한 뒤 같은 세션에 새 토큰을 저장한다. 로그아웃은 세션에 폐기 시각을 기록한다. 이후 갱신은 토큰의 사용 여부와 연결된 세션의 폐기·만료 여부를 함께 확인한다. 새 토큰의 쿠키 수명은 기존 세션의 남은 시간으로 계산한다. [AuthService](../../../src/main/java/com/myshelf/auth/application/service/AuthService.java)

예를 들어 첫 로그인에서 토큰 A를 받고 갱신으로 토큰 B를 받으면, A에만 `used_at`이 생긴다. B로 로그아웃하면 세션에 `revoked_at`이 생긴다. B의 `used_at`은 여전히 비어 있을 수 있지만 이후 갱신은 세션 폐기 검사에서 거절된다. 이미 발급된 Access Token은 별도의 만료 시각까지 유효할 수 있다. [Feature 6 인증 세션 계획](../../planning/feature-6-auth-session-management.md)

## 2. 도메인 검사와 조건부 업데이트

`AuthSession.isValid(now)`는 조회한 세션의 폐기·만료 상태를 판단한다. `RefreshToken.use(now)`는 도메인 객체에 사용 시각을 기록한다. 두 도메인 객체가 담고 있는 값은 그 요청이 읽은 상태다.

예를 들어 세션 잠금 없이 두 갱신 요청이 같은 토큰을 읽으면 둘 다 `usedAt == null`로 판단할 수 있다. PostgreSQL의 기본 격리 수준인 `READ COMMITTED`에서는 같은 행을 업데이트하려는 두 번째 요청이 첫 번째 요청의 커밋을 기다린 뒤 `WHERE used_at IS NULL`을 다시 검사한다. 첫 요청이 이미 사용 시각을 기록했다면 두 번째 요청이 변경한 행은 `0`건이다. [PostgreSQL의 UPDATE 조건 재검사](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-READ-COMMITTED)

V8의 부분 유니크 인덱스는 한 세션에서 `used_at IS NULL`인 토큰 행을 최대 하나로 제한한다. 기존 토큰의 사용 처리를 먼저 실행해야 새 토큰을 저장할 수 있다. 두 작업은 한 트랜잭션으로 묶여서 새 토큰 저장이 실패하면 기존 토큰의 사용 처리도 롤백된다. [Flyway V8](../../../src/main/resources/db/migration/V8__create_auth_sessions.sql)

영향을 받은 행 수는 액션에 따라 의미가 다르다. 갱신에서 `0`건은 기존 토큰을 소비하지 못했다는 뜻이므로 새 토큰을 발급하지 않는다. 로그아웃에서 세션을 찾아 업데이트를 실행했는데 `0`건이라면, 예를 들어 앞선 로그아웃이 먼저 폐기한 경우다. `WHERE revoked_at IS NULL`이 최초 폐기 시각을 보존하고, 컨트롤러는 쿠키 만료 헤더와 `204`를 반환한다. [조건부 업데이트 구현](../../../src/main/java/com/myshelf/auth/adapter/out/persistence/AuthSessionJpaRepository.java)

토큰을 처음부터 찾지 못했다면 세션 업데이트를 건너뛴다. 응답은 같은 `204`이며, 이 경우에도 보장의 범위는 제출된 토큰과 쿠키 만료 지시까지다. [로그아웃 성공 범위](../authentication/logout-and-refresh-missing-session.md#로그아웃에서-204가-보장하는-범위)

## 3. 로그아웃과 갱신이 겹칠 때의 세션 잠금

로그아웃은 `auth_sessions` 행을 업데이트하고, 토큰 소비는 `refresh_tokens` 행을 업데이트한다. 토큰 소비 SQL이 세션 상태까지 조건으로 읽더라도, 로그아웃이 아직 커밋하지 않았다면 폐기 전 세션 상태를 볼 수 있다. 두 작업의 순서를 맞추기 위해 갱신은 먼저 `@Lock(PESSIMISTIC_WRITE)`로 **같은 인증 세션 행을 잠근다**. [Spring Data JPA 잠금 문서](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html), [PostgreSQL 행 잠금 문서](https://www.postgresql.org/docs/current/explicit-locking.html#LOCKING-ROWS)

세션 상태를 조건에만 넣었을 때는 다음 순서가 가능하다.

1. 로그아웃이 세션의 `revoked_at`을 기록하고 아직 커밋하지 않은 상태다.
2. 갱신의 토큰 `UPDATE`가 이전에 커밋된 세션 상태를 읽고, 다른 테이블의 토큰 행을 소비한다.
3. 로그아웃과 갱신이 각각 커밋한다. 세션 상태를 조건에 넣어도 토큰 소비가 세션 쓰기를 기다린다는 보장은 없다.

이 상황을 피하려고 갱신은 다음 순서로 실행한다. 세션과 토큰을 먼저 읽어 둔 상태에서 잠그면 이전에 읽은 값을 검사할 수 있으므로, 잠금 조회를 세션 유효성 검사 앞에 둔다. [PostgreSQL의 READ COMMITTED](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-READ-COMMITTED)

1. 토큰 해시로 세션을 찾고 잠근다. 쿼리의 `EXISTS`는 그 세션을 가리키는 토큰이 있는지 확인한다.
2. 토큰을 조회하고 잠금 조회에서 가져온 세션으로 유효성을 판단한다.
3. 기존 토큰을 조건부로 소비하고 성공한 경우 새 토큰을 저장한다. 잠금은 트랜잭션이 끝날 때까지 유지된다.

| 먼저 세션 행을 잠근 작업 | 다음 작업 |
| --- | --- |
| 로그아웃 | 갱신은 로그아웃 커밋을 기다린 뒤 폐기 상태를 읽고 `401`로 종료한다. |
| 갱신 | 로그아웃의 세션 업데이트가 갱신 트랜잭션 종료를 기다린다. 이후 세션이 폐기되면 갱신에서 발급한 Refresh Token도 다음 갱신에 쓸 수 없다. |

잠금 쿼리의 바깥 조회 대상은 `AuthSessionEntity`다. PostgreSQL에서는 최종 SQL의 잠금 절이 잠글 행을 정한다. `FOR UPDATE OF s`는 별칭 `s`의 행을 대상으로 하고, `OF` 없이 쓰면 같은 조회에서 조인한 테이블의 행에도 잠금이 걸릴 수 있다. MyShelf의 잠금 조회는 토큰을 `EXISTS` 조건에서 사용하고 바깥에서 세션을 조회한다. [PostgreSQL의 SELECT 잠금 절](https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE), [세션 잠금 조회 코드](../../../src/main/java/com/myshelf/auth/adapter/out/persistence/AuthSessionJpaRepository.java)

## 4. 갱신 응답을 받지 못한 경우

DB 커밋과 브라우저의 응답 수신은 서로 다른 시점에 일어난다. DB가 이미 A를 소비하고 B를 저장했는데 응답이 유실되면, 브라우저는 A를 계속 가지고 있을 수 있다. 현재 서비스는 사용된 토큰이 들어오면 `401`을 반환한다. 재시도 허용이나 토큰 재사용 시 세션 전체를 폐기하는 정책은 Feature 6의 별도 결정 사항이다. [Feature 6 인증 세션 계획](../../planning/feature-6-auth-session-management.md)

## 5. 검증할 시나리오

- 같은 토큰으로 동시에 갱신하면 한 요청만 성공하고 세션에 미사용 토큰이 하나만 남는지 확인한다.
- 로그아웃과 갱신을 각각 먼저 실행하는 경우에 잠금 대기와 최종 폐기 상태를 확인한다.
- 기존 토큰 사용 처리 뒤 새 토큰 저장이 실패하면 기존 토큰의 사용 시각이 롤백되는지 확인한다.

위 시나리오는 PostgreSQL 통합 검증 항목이다. 조회 결과가 없을 때의 응답은 [로그아웃과 토큰 갱신에서 세션을 찾지 못했을 때](../authentication/logout-and-refresh-missing-session.md)에 정리되어 있다.

동시성 검증에서는 별도 트랜잭션 두 개를 사용하고, 한쪽이 잠금을 얻었다는 신호를 확인한 뒤 다른 쪽을 실행한다. 그래야 두 요청을 한 트랜잭션에서 순차 호출한 검증이나, 실행 순서가 우연히 정해지는 테스트와 구별할 수 있다. [영속성 통합 테스트](../../../src/test/java/com/myshelf/auth/adapter/out/persistence/AuthSessionPersistenceAdapterIntegrationTest.java)
