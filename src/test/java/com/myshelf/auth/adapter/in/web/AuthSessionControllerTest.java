package com.myshelf.auth.adapter.in.web;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.myshelf.auth.adapter.in.security.ProblemDetailAuthenticationEntryPoint;
import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.model.RefreshResult;
import com.myshelf.auth.application.port.in.LogoutUseCase;
import com.myshelf.auth.application.port.in.RefreshUseCase;
import com.myshelf.global.config.SecurityConfig;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// 실제 보안 필터와 컨트롤러를 통과시켜 HTTP 계약을 확인한다. 유스케이스는 모킹한다.
@WebMvcTest({RefreshController.class, LogoutController.class})
@Import({SecurityConfig.class, ProblemDetailAuthenticationEntryPoint.class})
@TestPropertySource(properties = "auth.browser.allowed-origin=http://localhost:5173")
class AuthSessionControllerTest {

  private static final String REFRESH_URL = "/api/auth/refresh";
  private static final String LOGOUT_URL = "/api/auth/logout";
  private static final String ALLOWED_ORIGIN = "http://localhost:5173";
  private static final String REQUEST_HEADER = "X-MyShelf-Request";
  private static final String COOKIE_NAME = "myshelf_refresh";

  @Autowired MockMvc mockMvc;

  @MockitoBean RefreshUseCase refreshUseCase;
  @MockitoBean LogoutUseCase logoutUseCase;
  @MockitoBean JwtDecoder jwtDecoder;
  @MockitoBean AuthenticationManager authenticationManager;
  @MockitoBean Clock clock;

  @ParameterizedTest
  @ValueSource(strings = {REFRESH_URL, LOGOUT_URL})
  void 요청_헤더가_없거나_출처가_다르면_403을_반환한다(String url) throws Exception {
    // 한 번에 조건 하나씩 어겨, 헤더가 없을 때와 출처가 다를 때 각각 차단되는지 본다.
    mockMvc
        .perform(post(url).header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN))
        .andExpect(status().isForbidden());

    mockMvc
        .perform(
            post(url)
                .header(HttpHeaders.ORIGIN, "https://other.example")
                .header(REQUEST_HEADER, "browser"))
        .andExpect(status().isForbidden());

    verifyNoInteractions(refreshUseCase, logoutUseCase);
  }

  @Test
  void 쿠키_없이_갱신하면_유스케이스를_호출하지_않고_401을_반환한다() throws Exception {
    // 보안 필터를 통과할 헤더는 갖춘다. 401이 쿠키 누락에 대한 응답인지 구분하기 위해서다.
    mockMvc
        .perform(browserPost(REFRESH_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("REFRESH_AUTHENTICATION_FAILED"));

    verifyNoInteractions(refreshUseCase);
  }

  @Test
  void 로그아웃하면_쿠키_값을_전달하고_삭제_쿠키와_204를_반환한다() throws Exception {
    // 이름과 Path를 기존 쿠키에 맞춰야 브라우저가 그 쿠키를 만료시킬 수 있다.
    mockMvc
        .perform(browserPost(LOGOUT_URL).cookie(new Cookie(COOKIE_NAME, "current-refresh-token")))
        .andExpect(status().isNoContent())
        .andExpect(
            header()
                .string(
                    HttpHeaders.SET_COOKIE,
                    allOf(
                        containsString(COOKIE_NAME + "=;"),
                        containsString("Path=/api/auth"),
                        containsString("Max-Age=0"))));

    verify(logoutUseCase).logout("current-refresh-token");
  }

  @Test
  void 갱신에_성공하면_액세스_토큰과_세션_만료에_맞춘_교체_쿠키를_반환한다() throws Exception {
    // 두 만료 시각을 다르게 두어 교체 쿠키 수명이 세션 만료를 기준으로 계산되는지 확인한다.
    Instant now = Instant.parse("2026-12-14T00:00:00Z");
    Instant accessTokenExpiresAt = now.plus(Duration.ofMinutes(15));
    Instant sessionExpiresAt = now.plus(Duration.ofHours(2));

    when(clock.instant()).thenReturn(now);
    when(refreshUseCase.refresh("current-refresh-token"))
        .thenReturn(
            new RefreshResult(
                new IssuedAccessToken("new-access-token", accessTokenExpiresAt),
                "new-refresh-token",
                sessionExpiresAt));

    // Refresh Token이 교체 쿠키에 담기고 응답 본문에는 노출되지 않는지 확인한다.
    mockMvc
        .perform(browserPost(REFRESH_URL).cookie(new Cookie(COOKIE_NAME, "current-refresh-token")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("new-access-token"))
        .andExpect(jsonPath("$.accessTokenExpiresAt").value(accessTokenExpiresAt.toString()))
        .andExpect(jsonPath("$.refreshToken").doesNotExist())
        .andExpect(cookie().value(COOKIE_NAME, "new-refresh-token"))
        .andExpect(cookie().path(COOKIE_NAME, "/api/auth"))
        .andExpect(cookie().maxAge(COOKIE_NAME, 7200));

    verify(refreshUseCase).refresh("current-refresh-token");
  }

  private MockHttpServletRequestBuilder browserPost(String url) {
    return post(url).header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN).header(REQUEST_HEADER, "browser");
  }
}
