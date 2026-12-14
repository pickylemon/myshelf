# Feature 6 — 인증 세션 관리

> 상태: **로그인 구현 · 토큰 갱신과 로그아웃 예정** · 브랜치: `feature/6-auth-session-management`
>
> 근거: 프론트 `BACKEND-TODO.local.md`의 BE-01~06 · [현재 인증 구조](../architecture/authentication.md)

## 1. 목표

Access Token이 만료되거나 브라우저를 새로고침해도 Refresh Token으로 로그인을 유지한다. 로그아웃하면 현재 로그인에서 발급한 Refresh Token을 더 이상 사용할 수 없도록 한다.

로그인은 Access Token 유효기간을 기존 30분에서 15분으로 줄이고, `accessTokenExpiresAt`을 응답한다. 로그인할 때 7일 고정 만료 세션과 첫 Refresh Token을 발급한다. 이 토큰을 사용하는 갱신과 로그아웃 API는 후속 작업이다.

## 2. 프론트 계약

경로는 백엔드 기준이다. 브라우저에서는 `/api` 접두사를 사용한다.

| API | 인증·입력 | 성공 응답·처리 | 상태 |
|---|---|---|---|
| `POST /auth/login` | 이메일·비밀번호 | 200, 토큰 응답 + Refresh 쿠키 발급 | 구현 |
| `POST /auth/refresh` | Refresh 쿠키, Access Token 불필요 | 200, 토큰 응답 + Refresh 쿠키 교체 | 예정 |
| `POST /auth/logout` | Refresh 쿠키, Access Token 불필요 | 현재 로그인 기록 폐기·쿠키 삭제, 204 | 예정 |

현재 로그인 응답이다. 갱신도 같은 응답 형식을 사용할 예정이다.

```json
{
  "accessToken": "<JWT>",
  "accessTokenExpiresAt": "2026-12-11T12:15:00Z"
}
```

- **Access Token:** 수명 15분. `accessTokenExpiresAt`은 실제 JWT `exp`와 동일한 UTC ISO 8601 시각이며, 응답에서 별도 필드로 제공한다.
- **Refresh Token:** 최초 로그인부터 최대 7일. 교체해도 만료 시각을 연장하지 않는다.
- **갱신 실패:** 쿠키 누락·무효·만료는 401 ProblemDetail. 예정 코드는 `REFRESH_AUTHENTICATION_FAILED`이며 최종 확정이 필요하다. DB 장애·5xx와 구분한다.
- **로그아웃:** 이미 없거나 만료된 로그인 기록도 204. 다른 기기의 로그인은 유지하며, 기존 Access Token은 만료까지 유효할 수 있다.

## 3. 핵심 작업

| 작업 | 해야 할 일 |
|---|---|
| Access Token 유효기간 변경 | 기본 유효기간을 15분으로 변경했다. |
| 만료 시각 응답 필드 추가 | 로그인 응답에 JWT `exp`를 `accessTokenExpiresAt`으로 전달한다. 갱신에도 같은 응답을 적용할 예정이다. |
| 로그인 기록과 Refresh Token 저장 | Flyway V8에 추가한 테이블에 세션과 Refresh Token 해시를 저장한다. 토큰 원문은 응답의 HttpOnly 쿠키로 전달한다. |
| 토큰 갱신 API 구현 | Refresh Token을 검증하고 새 Access Token을 발급한다. 기존 Refresh Token 사용 처리와 새 토큰 저장은 하나의 원자적 작업으로 수행한다. |
| 로그아웃 API 구현 | 현재 로그인에서 발급·교체한 Refresh Token을 모두 무효화하고 쿠키를 삭제한다. |
| 쿠키 설정과 CSRF 방어 적용 | 아래 쿠키 속성과 요청 검증을 적용하고, 프록시 경유 요청과 보안 필터 동작을 확인한다. |
| 프론트 연동과 API 문서 확인 | 생성 OpenAPI와 실제 응답을 대조하고 회원가입 201 문서 불일치를 재확인한다. 현재 로그인 구현은 [인증 아키텍처](../architecture/authentication.md)에서 확인한다. |

로그인은 **`myshelf_refresh`** 쿠키에 HttpOnly, Secure, SameSite=Lax, Path=`/api/auth`를 적용하고 Domain을 생략한다. 쿠키 수명은 세션 만료까지 남은 시간이다. 갱신·로그아웃에서도 같은 쿠키 범위를 사용할 예정이다. 현재 `Secure=true`이므로 로컬 브라우저와 운영 HTTPS에서의 동작을 확인한다.

CSRF 방어는 `X-MyShelf-Request: browser` 필수 검사·허용 Origin 검증·엄격한 CORS를 적용한다. SameSite만으로 완료 처리하지 않는다. Refresh·로그아웃은 만료된 Access Token에 막히지 않도록 보안 필터를 검토한다.

## 4. 구현 전에 결정할 사항

- **로그인 기록을 얼마나 보존할 것인가?** V8에 정의한 세션·토큰 테이블을 기준으로, 만료 세션과 교체 이력의 보존 기간 및 정리 방식을 정한다.
- **동시에 갱신 요청이 오면 어떻게 처리할 것인가?** DB 잠금 또는 조건부 갱신 방식과 중복 요청의 응답을 정한다.
- **이미 사용한 Refresh Token이 다시 오면 어떻게 처리할 것인가?** 현재 로그인 전체를 폐기할지, 정상 탭의 동시 요청이나 갱신 응답 유실을 허용할지 정한다. 프론트 모의 서버의 정책은 아직 실제 서버의 확정 정책이 아니다.
- **실패하거나 로그아웃과 겹쳐도 어떤 상태를 보장할 것인가?** 로그인 저장에 실패하면 성공 응답을 막고, 재사용 거부에 필요한 폐기는 롤백되지 않도록 한다. 갱신이 로그아웃된 기록을 다시 활성화해서는 안 된다.
- **재로그인과 보안 오류를 어떻게 처리할 것인가?** 이전 로그인 기록의 처리, Refresh 오류 코드, 헤더·Origin 검증 범위와 거절 응답을 정한다.

프론트의 Web Locks는 탭 간 요청 순서를 조정할 뿐, 서버의 동시성 제어를 대신하지 않는다.

## 5. 완료 기준

- [ ] Access Token 유효기간이 15분이고, 응답의 `accessTokenExpiresAt`이 JWT `exp`와 일치한다.
- [ ] 로그인 → 새로고침 후 인증 복원 → 토큰 갱신 → 로그아웃이 동작하며, 최초 로그인 후 7일이 지나면 갱신을 거부한다.
- [ ] 무효·만료·사용 완료 Refresh Token, 동시 갱신, 로그아웃과의 경합, 응답 유실·DB 장애를 정한 정책대로 처리한다.
- [ ] 실제 브라우저에서 쿠키 발급·교체·삭제, 여러 탭의 인증 상태, CSRF 방어와 프록시 경유 동작을 확인한다.
- [ ] 기존 인증 테스트와 DB 통합 테스트, 빌드·Spotless·CI를 확인한다. 생성 OpenAPI와 프론트 계약을 대조하고 프론트의 만료 시각 누락 허용 처리를 정리한다.

**제외 범위:** 전체 기기 로그아웃, Access Token 블랙리스트, 소셜 로그인, Redis 기반 Refresh 저장.

기존 [도서 조회·정렬 계획](./feature-6-book-browsing-and-ordering.md)에도 Feature 6 번호가 있으며, 이번 인증 작업과는 별개다.
