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
    mockMvc
        .perform(browserPost(REFRESH_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("REFRESH_AUTHENTICATION_FAILED"));

    verifyNoInteractions(refreshUseCase);
  }

  @Test
  void 로그아웃하면_쿠키_값을_전달하고_삭제_쿠키와_204를_반환한다() throws Exception {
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
