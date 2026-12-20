# 인증 세션으로 이해한 JPA 조회와 조건부 업데이트

## 1. 토큰과 세션을 한 번에 조회하는 JOIN FETCH

`RefreshTokenEntity`는 인증 세션을 `@ManyToOne(fetch = FetchType.LAZY)`로 참조한다. 토큰만 조회한 뒤 매핑에서 세션의 `revokedAt` 같은 값을 읽으면, 세션이 영속성 컨텍스트에 없을 때 Hibernate가 추가 `SELECT`를 실행할 수 있다. [Hibernate 연관관계 조회 문서](https://docs.hibernate.org/orm/7.4/querylanguage/html_single/#association-fetching)

로그아웃에서는 세션의 폐기 시각을 읽어야 한다. `findWithSessionByTokenHash()`는 토큰을 조회하면서 연결된 세션도 함께 가져온다. 다음 쿼리의 반환값은 `SELECT r`에 해당하는 토큰 엔티티다. 세션은 `r.authSession`을 통해 접근한다.

```jpql
SELECT r FROM RefreshTokenEntity r
JOIN FETCH r.authSession
WHERE r.tokenHash = :tokenHash
```

`tokenHash`는 유니크하므로 이 조회는 최대 한 토큰을 반환한다. 여기서 `JOIN FETCH`를 쓴 이유는 목록 조회의 N+1보다 구체적이다. 로그아웃에서 항상 필요한 세션을 토큰과 한 번의 조회로 가져와, 매핑 중에 세션 데이터를 따로 읽는 상황을 줄인다. [Flyway V8](../../../src/main/resources/db/migration/V8__create_auth_sessions.sql)

파생 쿼리 `findByTokenHash()`에서는 메서드 이름의 `ByTokenHash`가 조회 조건이 된다. 예를 들어 이름을 `findSessionIdByTokenHash()`로 붙여도 앞의 `SessionId`만으로 조회 필드가 바뀌지는 않는다. 세션 ID만 반환하려면 `select r.authSession.id`처럼 조회 대상을 지정할 수 있다. MyShelf의 로그아웃에서는 실제 `revokedAt`을 보고 `AuthSession.revoke()`를 호출하므로 세션 객체를 읽는다. [Spring Data JPA 메서드 이름 규칙](https://docs.spring.io/spring-data/jpa/reference/repositories/query-methods-details.html)

## 2. 세션을 조회하는 것과 도메인 객체를 만드는 것

로그아웃에서 어댑터는 함께 읽은 세션 엔티티를 `AuthSession` 도메인 객체로 변환한다. 서비스의 `revoke()`는 그 객체의 `revokedAt`을 보고 최초 폐기 시각을 결정한다.

갱신에서는 이미 별도 조회로 세션 행을 잠그고 `AuthSession`을 만들었다. 뒤이어 토큰을 조회할 때는 `JOIN FETCH` 없이 토큰을 가져오고, `RefreshTokenEntity.toDomain(token, authSession)`에 앞에서 만든 객체를 넘긴다. 매퍼가 토큰의 JPA 연관관계에 접근하거나 같은 세션을 다시 도메인 객체로 복사할 필요가 없다. [토큰 영속성 어댑터](../../../src/main/java/com/myshelf/auth/adapter/out/persistence/RefreshTokenPersistenceAdapter.java)

세션을 먼저 잠금 조회한 상태에서, 토큰 매퍼가 다시 `AuthSessionEntity.toDomain(token.getAuthSession())`을 호출했다면 같은 영속성 컨텍스트의 세션 데이터를 재사용할 수 있다. 이 경우에도 `toDomain()`의 `new AuthSession(...)` 때문에 **값을 복사한 도메인 객체가 하나 더 생긴다.** JPA 엔티티에 대한 추가 SQL 실행 여부와 자바 객체 생성 횟수는 따로 확인해야 한다. 도메인 객체의 getter는 복사된 필드 값을 읽는다. [세션 엔티티 매퍼](../../../src/main/java/com/myshelf/auth/adapter/out/persistence/AuthSessionEntity.java)

| 흐름 | SQL에서 확인할 내용 |
| --- | --- |
| 로그아웃 | 토큰 조회의 `JOIN`이 세션을 함께 읽는다. 일치하는 세션을 찾으면 조건부 폐기 `UPDATE`를 실행한다. |
| 갱신 | 세션 잠금 조회와 토큰 조회가 순서대로 실행된다. 두 번째 조회에서 세션 연관관계를 로딩하는 추가 `SELECT`가 필요한지 확인한다. 이후 기존 토큰의 `UPDATE`와 새 토큰의 `INSERT`를 확인한다. |

위 표는 코드의 조회 목적을 기준으로 정리한 예상 흐름이다. 로컬 프로필의 `org.hibernate.SQL` 로그로 실제 SQL을 확인할 수 있다. 토큰 저장 시 앱에서 부여한 ID에 대한 `merge()`가 추가 조회를 만들 수 있으므로, 전체 SQL 개수는 로그를 기준으로 기록한다. [로컬 SQL 로깅 설정](../../../src/main/resources/application-local.yaml), [Spring Data JPA의 엔티티 저장](https://docs.spring.io/spring-data/jpa/reference/jpa/entity-persistence.html)

## 3. 외래 키를 연결하는 getReferenceById()

새 토큰을 저장할 때 어댑터는 `authSessionJpaRepository.getReferenceById(token.getAuthSession().getId())`로 세션 참조를 얻는다. 그 참조를 `RefreshTokenEntity`에 넣으면 JPA가 토큰의 `auth_session_id`를 연결한다. 로그인에서는 앞 단계에서 저장한 세션을, 갱신에서는 잠금 조회한 기존 세션을 참조한다.

`getReferenceById()`는 ID를 기준으로 엔티티 참조를 반환한다. 구현체는 상태를 지연 로딩할 수 있어서 호출 즉시 세션의 전체 데이터를 읽을 필요가 없다. 참조가 반환됐다는 사실만으로 행의 존재를 확인했다고 볼 수 없다. [Spring Data JPA getReferenceById 문서](https://docs.spring.io/spring-data/jpa/docs/current/api/org/springframework/data/jpa/repository/JpaRepository.html#getReferenceById(ID))

토큰의 외래 키를 연결할 때는 세션 ID면 충분하다. 갱신 가능 여부를 판단할 때는 현재 `revokedAt`과 `expiresAt`이 필요하고, 갱신과 로그아웃의 순서도 맞춰야 한다. 그래서 갱신 시작 시점의 조회에는 쓰기 잠금을 사용한다.

## 4. @Query, @Param, @Modifying

`useIfActive()`는 같은 트랜잭션에서 기존 토큰의 사용 시각을 조건부로 기록한다. 아래 JPQL은 DB 테이블명과 열 이름 대신 엔티티명과 필드명을 사용한다. [RefreshTokenJpaRepository](../../../src/main/java/com/myshelf/auth/adapter/out/persistence/RefreshTokenJpaRepository.java)

```java
@Modifying
@Query("""
    UPDATE RefreshTokenEntity r
    SET r.usedAt = :usedAt
    WHERE r.id = :id
    AND r.usedAt IS NULL
    AND r.authSession.expiresAt > :usedAt
    AND r.authSession.revokedAt IS NULL
    """)
int useIfActive(@Param("id") UUID tokenId, @Param("usedAt") Instant usedAt);
```

- `@Query`는 실행할 JPQL을 지정한다. `@Param("id")`는 자바 인자 `tokenId`를 쿼리의 `:id`에 연결한다.
- `@Modifying`은 Spring Data JPA가 이 `@Query`를 `executeUpdate()`로 실행하게 한다. 쓰기 트랜잭션의 경계는 `AuthService.refresh()`의 `@Transactional`이 정한다.
- DB의 변경 건수는 `1`이면 이번 요청이 토큰을 소비했고, `0`이면 쿼리 조건에 맞는 행이 없었다는 뜻이다. 어댑터는 이를 `boolean`으로 바꾸고, 서비스는 `false`일 때 새 토큰 발급을 중단한다. 로그아웃은 조건부 업데이트 결과가 `0`건이어도 성공 계약을 충족하므로 리포지토리 반환 타입이 `void`다. [로그아웃 성공 범위](../authentication/logout-and-refresh-missing-session.md#로그아웃에서-204가-보장하는-범위)

JPQL의 변경 쿼리는 DB 행을 직접 갱신한다. 이미 로딩된 엔티티의 필드 값은 그 결과를 자동으로 반영하지 않는다. 조건부 업데이트가 DB에서 어떤 경합을 막는지는 [토큰 갱신과 로그아웃의 동시성](../concurrency/refresh-token-rotation-and-logout.md)에서 다룬다. [Spring Data JPA 변경 쿼리 문서](https://docs.spring.io/spring-data/jpa/reference/jpa/query-methods.html#jpa.modifying-queries)

## 5. save()를 호출하는 흐름과 비교

`save()`는 Spring Data JPA의 새 엔티티 판단에 따라 `persist()` 또는 `merge()`를 호출한다. 현재 토큰 엔티티는 앱에서 ID를 먼저 넣고 버전 필드를 두지 않으므로 기본 판단에서는 `merge()`를 사용한다. 새 토큰을 저장하는 데는 이 흐름을 사용한다. [Spring Data JPA의 엔티티 저장](https://docs.spring.io/spring-data/jpa/reference/jpa/entity-persistence.html)

기존 토큰을 소비할 때는 **현재 DB의 `used_at`이 비어 있을 때만 쓰고, 몇 행이 바뀌었는지 알아야** 한다. 서비스에서 가져온 토큰을 변경한 뒤 `save()`를 호출하는 흐름에는 이 조건과 결과가 추가되지 않는다. MyShelf는 사용 시각을 기록하는 UPDATE를 먼저 실행하고 성공 건수를 받은 뒤 새 토큰을 저장한다. 이미 로딩된 엔티티의 DB 상태를 다시 확인하는 테스트에서는 새 트랜잭션에서 읽거나 영속성 컨텍스트를 비운 뒤 읽을 수 있다. [Spring Data JPA 변경 쿼리 문서](https://docs.spring.io/spring-data/jpa/reference/jpa/query-methods.html#jpa.modifying-queries)
