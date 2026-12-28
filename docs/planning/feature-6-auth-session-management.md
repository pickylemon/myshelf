# Feature 6 — 인증 세션 관리

> 상태: **로그인·토큰 갱신·로그아웃 구현 · 통합 및 브라우저 검증 필요** · 브랜치: `feature/6-auth-session-management`
>
> 근거: 프론트 `BACKEND-TODO.local.md`의 BE-01~06 · [현재 인증 구조](../architecture/authentication.md)

## 1. 목표

Access Token이 만료되거나 브라우저를 새로고침해도 Refresh Token으로 로그인을 유지한다. 로그아웃에서는 제출된 Refresh Token의 갱신 가능성을 제거하고, 브라우저에 Refresh Token 쿠키 만료를 지시한다.

로그인은 Access Token 유효기간을 기존 30분에서 15분으로 줄이고, `accessTokenExpiresAt`을 응답한다. 로그인할 때 7일 고정 만료 세션과 첫 Refresh Token을 발급한다. 갱신과 로그아웃은 이 쿠키를 사용한다.

## 2. 프론트 계약

아래 경로는 Spring 컨트롤러와 브라우저가 공통으로 사용하는 API 경로다.

| API | 인증·입력 | 성공 응답·처리 | 상태 |
|---|---|---|---|
| `POST /api/auth/login` | 이메일·비밀번호 | 200, 토큰 응답 + Refresh 쿠키 발급 | 구현 |
| `POST /api/auth/refresh` | Refresh 쿠키, Access Token 불필요 | 200, 토큰 응답 + Refresh 쿠키 교체 | 구현 |
| `POST /api/auth/logout` | Refresh 쿠키 생략 가능, Access Token 불필요 | 204, Refresh 쿠키 만료 지시 | 구현 |

로그인과 갱신은 같은 JSON 응답 형식을 사용한다.

```json
{
  "accessToken": "<JWT>",
  "accessTokenExpiresAt": "2026-12-11T12:15:00Z"
}
```

- **Access Token:** 수명 15분. `accessTokenExpiresAt`은 실제 JWT `exp`와 동일한 UTC ISO 8601 시각이며, 응답에서 별도 필드로 제공한다.
- **Refresh Token:** 최초 로그인부터 최대 7일. 교체해도 만료 시각을 연장하지 않는다.
- **갱신 실패**는 `401 Unauthorized`와 `REFRESH_AUTHENTICATION_FAILED` ProblemDetail로 응답한다. 쿠키 누락, 토큰 미조회·재사용, 세션 만료·폐기가 해당한다. DB 장애는 서버 오류로 구분한다.

### 로그아웃 성공 계약

- **애플리케이션**은 제출된 Refresh Token으로 이후 인증을 갱신할 수 없는 상태를 보장한다. 토큰으로 세션을 식별하면 폐기하고, 이미 폐기됐다면 최초 폐기 시각을 유지한다. 조회가 정상적으로 끝났지만 일치하는 토큰 행이 없다면 제출된 토큰은 갱신에 사용할 수 없으므로 DB 변경 없이 정상 종료한다.
- **컨트롤러**는 `204 No Content`와 함께 `Set-Cookie`로 `myshelf_refresh` 쿠키의 만료를 지시한다. 쿠키가 생략된 요청도 같은 응답을 받는다.

`204`의 보장 범위는 요청에 제출된 토큰과 응답의 쿠키 만료 지시까지다. 토큰을 찾지 못한 경우 사용자가 종료하려던 세션은 여전히 활성 상태일 수 있다. 이미 발급된 Access Token도 자체 만료 시각까지 유효할 수 있다. DB 조회·폐기 실패는 정상 미조회와 구분한다.

## 3. 핵심 작업

| 작업 | 해야 할 일 |
|---|---|
| Access Token 유효기간 변경 | 기본 유효기간을 15분으로 변경했다. |
| 만료 시각 응답 필드 추가 | 로그인·갱신 응답에 JWT `exp`를 `accessTokenExpiresAt`으로 전달한다. |
| 로그인 기록과 Refresh Token 저장 | Flyway V8에 추가한 테이블에 세션과 Refresh Token 해시를 저장한다. 토큰 원문은 응답의 HttpOnly 쿠키로 전달한다. |
| 토큰 갱신 API 구현 | Refresh Token을 검증하고 새 Access Token을 발급한다. 기존 Refresh Token 사용 처리와 새 토큰 저장은 하나의 원자적 작업으로 수행한다. |
| 로그아웃 API 구현 | 제출된 Refresh Token이 가리키는 세션을 폐기하고, 쿠키 만료 헤더와 `204`를 반환한다. |
| 쿠키 설정과 CSRF 방어 적용 | 아래 쿠키 속성과 요청 검증을 적용하고, 프록시 경유 요청과 보안 필터 동작을 확인한다. |
| 프론트 연동과 API 문서 확인 | 생성 OpenAPI와 실제 응답을 대조하고 회원가입 201 문서 불일치를 재확인한다. 현재 로그인 구현은 [인증 아키텍처](../architecture/authentication.md)에서 확인한다. |

로그인·갱신은 **`myshelf_refresh`** 쿠키에 HttpOnly, Secure, SameSite=Lax, Path=`/api/auth`를 적용하고 Domain을 생략한다. 쿠키 수명은 세션 만료까지 남은 시간이다. 로그아웃은 같은 범위에 만료 쿠키를 내려준다. 현재 `Secure=true`이므로 로컬 브라우저와 운영 HTTPS에서의 동작을 확인한다.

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
- [ ] 활성 세션 폐기, 이미 폐기된 세션, 토큰 미조회 모두 쿠키 만료 헤더와 `204`를 반환하고, 미조회 요청은 세션 상태를 변경하지 않는다.
- [ ] 무효·만료·사용 완료 Refresh Token, 동시 갱신, 로그아웃과의 경합, 응답 유실·DB 장애를 정한 정책대로 처리한다.
- [ ] 실제 브라우저에서 쿠키 발급·교체·삭제, 여러 탭의 인증 상태, CSRF 방어와 프록시 경유 동작을 확인한다.
- [ ] 기존 인증 테스트와 DB 통합 테스트, 빌드·Spotless·CI를 확인한다. 생성 OpenAPI와 프론트 계약을 대조하고 프론트의 만료 시각 누락 허용 처리를 정리한다.

**제외 범위:** 전체 기기 로그아웃, Access Token 블랙리스트, 소셜 로그인, Redis 기반 Refresh 저장.

기존 [도서 조회·정렬 계획](./feature-6-book-browsing-and-ordering.md)에도 Feature 6 번호가 있으며, 이번 인증 작업과는 별개다.
