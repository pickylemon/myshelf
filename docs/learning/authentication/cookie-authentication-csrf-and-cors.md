# 쿠키 기반 로그아웃·갱신에서 CSRF와 CORS

## 1. 쿠키를 사용하는 요청에 CSRF 방어가 필요한 이유

MyShelf는 Refresh Token을 `myshelf_refresh` 쿠키에 저장한다. 브라우저는 쿠키의 도메인·경로·사이트 조건에 맞으면 요청에 쿠키를 자동으로 붙일 수 있다. CSRF는 다른 사이트가 이 자동 전송을 이용해 사용자가 원치 않는 상태 변경 요청을 보내게 하는 문제다. 로그아웃은 세션을 폐기하고, 갱신은 기존 토큰을 소비해 새 토큰으로 교체하므로 두 요청 모두 서버 상태를 바꾼다. [OWASP CSRF 방어 가이드](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html)

`HttpOnly`는 브라우저의 자바스크립트가 쿠키 값을 읽는 것을 제한한다. `Secure`는 운영 HTTPS에서 쿠키를 전송하도록 하고, `Path=/api/auth`는 쿠키가 첨부되는 요청 경로를 제한한다. `SameSite=Lax`는 사이트 간 쿠키 전송 범위를 줄인다. MyShelf는 이 쿠키 속성과 함께 서버에서 요청 헤더도 검사한다. [MDN Set-Cookie 문서](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie)

쿠키에서 말하는 **사이트**와 CORS에서 말하는 **출처**는 기준이 다르다. 예를 들어 `https://app.example.com`과 `https://api.example.com`은 스킴과 등록 가능한 도메인이 같아서 같은 사이트에 속하지만, 호스트가 달라 출처는 다르다. `SameSite=Lax`는 사이트를 기준으로 브라우저가 쿠키를 붙일지 판단한다. MyShelf의 `Origin` 검사는 정확한 프론트 출처를 기준으로 요청을 받아들인다. [MDN의 사이트 정의](https://developer.mozilla.org/en-US/docs/Glossary/Site)

## 2. MyShelf의 요청 검증

`SecurityConfig`의 필터는 `OrRequestMatcher`로 `POST /api/auth/logout`과 `POST /api/auth/refresh`에 적용된다. 브라우저 요청이 컨트롤러에 도달하기 전에 두 조건을 확인한다. [SecurityConfig](../../../src/main/java/com/myshelf/global/config/SecurityConfig.java)

| 검사 항목 | 기대값 |
| --- | --- |
| `Origin` | `auth.browser.allowed-origin`에 설정한 프론트 출처. 로컬은 `http://localhost:5173`이고 운영은 `AUTH_BROWSER_ALLOWED_ORIGIN`으로 설정한다. |
| `X-MyShelf-Request` | 프론트 코드가 요청에 지정한 `browser` |

둘 중 하나라도 누락되거나 값이 다르면 필터가 `403 Forbidden`을 반환한다. 두 조건을 통과하면 컨트롤러와 서비스가 쿠키의 Refresh Token을 처리한다. 갱신 요청의 쿠키나 세션이 유효하지 않을 때 사용하는 `401 Unauthorized`는 이 다음 단계의 응답이다.

프론트에서는 아래처럼 커스텀 헤더를 지정한다. `Origin`은 브라우저가 설정하며, 쿠키도 브라우저가 전송 조건을 판단해 붙인다. 커스텀 헤더 값 `browser`는 공개된 고정값이다. 방어 효과는 브라우저가 일반 HTML 폼 제출에 커스텀 헤더를 붙이지 않고, 다른 출처의 자바스크립트가 이 헤더를 보내려 할 때 사전 요청을 거친다는 점에서 나온다. 토큰의 유효성은 이후 서버에서 검증한다. [MDN Origin 문서](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Origin), [OWASP 커스텀 헤더 검증 안내](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html#employing-custom-request-headers-for-ajaxapi)

```javascript
fetch("/api/auth/refresh", {
  method: "POST",
  headers: { "X-MyShelf-Request": "browser" },
});
```

`permitAll()`은 Access Token 없이도 요청할 수 있게 하는 인가 설정이다. 커스텀 요청 필터는 그대로 실행된다. 프론트가 만료된 Bearer 토큰을 요청에 붙이면 Resource Server 필터가 인증을 시도하고 컨트롤러 전에 `401`을 반환할 수 있다. 쿠키 기반 갱신·로그아웃을 호출하는 코드는 Bearer 헤더 없이 보내는지 확인해야 한다. [Spring Security Bearer 필터 구현](https://github.com/spring-projects/spring-security/blob/main/oauth2/oauth2-resource-server/src/main/java/org/springframework/security/oauth2/server/resource/web/authentication/BearerTokenAuthenticationFilter.java)

## 3. CORS의 역할

출처는 **스킴·호스트·포트**의 조합이다. 브라우저가 현재 페이지와 다른 출처의 API를 호출할 때 CORS 응답 헤더를 보고 요청이나 응답에 대한 접근을 판단한다. 다른 출처에서 `X-MyShelf-Request` 같은 커스텀 헤더를 보내려 하면 브라우저는 먼저 `OPTIONS` 사전 요청을 보낸다. 일반 HTML 폼은 커스텀 헤더 없이도 다른 출처로 요청을 보낼 수 있으므로, 서버가 로그아웃·갱신의 실제 요청을 검사하는 이유가 여기에 있다. [MDN CORS 문서](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS), [OWASP 커스텀 헤더 검증 안내](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html#employing-custom-request-headers-for-ajaxapi)

예를 들어 로컬 화면이 `http://localhost:5173`에서 상대 주소 `/api/auth/refresh`를 호출하고 Vite가 백엔드로 전달하면, 브라우저가 보는 요청 URL도 `localhost:5173`이다. 운영에서 Nginx가 화면과 `/api/`를 같은 HTTPS 도메인으로 제공하는 경우도 브라우저 기준으로 같은 출처다. 프론트가 다른 출처의 API를 직접 호출하는 배포에서는 허용할 출처, 커스텀 헤더, 쿠키를 포함한 요청의 CORS 정책을 별도로 설정해야 한다.

| 브라우저가 보내는 요청 | 브라우저와 서버의 처리 |
| --- | --- |
| 같은 출처의 `fetch` | 커스텀 헤더를 담은 `POST`가 바로 전송된다. MyShelf 서버가 `Origin`과 커스텀 헤더를 검사한다. |
| 다른 출처의 `fetch`와 커스텀 헤더 | 브라우저가 `OPTIONS`로 해당 출처·메서드·헤더가 허용되는지 확인한다. 사전 요청이 통과해야 실제 `POST`를 보낸다. |
| 사전 요청이 필요 없는 사이트 간 폼 전송 | 브라우저가 요청을 보낼 수 있다. 서버는 실제 요청에서 `Origin`과 커스텀 헤더를 검사한다. |

다른 출처의 API에 쿠키를 보내는 배포를 구성한다면 브라우저 요청의 `credentials: "include"`와 서버의 자격 증명 허용, 구체적인 허용 출처가 필요하다. 쿠키의 `SameSite`, `Secure`, `Path` 조건도 함께 적용된다. 현재 MyShelf 보안 설정은 두 `POST` 요청의 헤더 검사를 구성하며, 다른 출처 프론트를 위한 CORS 허용 목록을 별도로 설정하지 않는다. [MDN CORS의 자격 증명 요청](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS#requests_with_credentials), [MyShelf 보안 설정](../../../src/main/java/com/myshelf/global/config/SecurityConfig.java)

## 4. 브라우저에서 확인할 동작

- 허용된 출처에서 쿠키와 커스텀 헤더를 보냈을 때 로그아웃·갱신 요청이 컨트롤러까지 도달하는지 확인한다.
- `Origin`이 다르거나 커스텀 헤더가 빠졌을 때 `403`으로 종료되는지 확인한다.
- 개발자 도구의 Network 탭에서 요청 URL·`Origin`·쿠키 전송 여부와 응답의 `Set-Cookie`를 확인한다.

웹 슬라이스 테스트는 잘못된 출처나 누락된 헤더가 두 엔드포인트에서 `403`을 반환하는지 검사한다. 로컬 Vite나 운영 Nginx를 실제 브라우저에서 경유할 때의 쿠키 전송과 헤더는 브라우저에서 확인할 항목이다. [웹 슬라이스 테스트](../../../src/test/java/com/myshelf/auth/adapter/in/web/AuthSessionControllerTest.java)
