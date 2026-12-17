package com.myshelf.auth.adapter.in.web;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.myshelf.auth.application.model.IssuedAccessToken;
import com.myshelf.auth.application.model.LoginResult;
import com.myshelf.auth.application.port.in.LoginCommand;
import com.myshelf.auth.application.port.in.LoginUseCase;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** HTTP 요청의 Command 변환, validation 및 인증 실패 응답 계약을 검증한다. */
@WebMvcTest(LoginController.class)
@AutoConfigureMockMvc(addFilters = false)
class LoginControllerTest {

  private static final String LOGIN_URL = "/api/auth/login";

  @Autowired MockMvc mockMvc;

  @Autowired ObjectMapper objectMapper;

  @MockitoBean LoginUseCase loginUseCase;

  @MockitoBean Clock clock;

  @Test
  void 로그인에_성공하면_액세스_토큰과_만료_시각을_반환하고_리프레시_쿠키를_설정한다() throws Exception {
    Instant now = Instant.parse("2026-12-14T00:00:00Z");
    Instant accessTokenExpiresAt = now.plus(Duration.ofMinutes(15));
    Instant sessionExpiresAt = now.plus(Duration.ofDays(7));

    when(clock.instant()).thenReturn(now);
    when(loginUseCase.login(any()))
        .thenReturn(
            new LoginResult(
                new IssuedAccessToken("issued-access-token", accessTokenExpiresAt),
                "issued-refresh-token",
                sessionExpiresAt));

    mockMvc
        .perform(
            post(LOGIN_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        new LoginRequestBody("user@example.com", "raw-password"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("issued-access-token"))
        .andExpect(jsonPath("$.accessTokenExpiresAt").value(accessTokenExpiresAt.toString()))
        .andExpect(jsonPath("$.refreshToken").doesNotExist())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                    .contains(
                        "myshelf_refresh=issued-refresh-token",
                        "HttpOnly",
                        "Path=/api/auth",
                        "Max-Age=604800",
                        "SameSite=Lax",
                        "Secure"));

    verify(loginUseCase).login(new LoginCommand("user@example.com", "raw-password"));
  }

  @ParameterizedTest(name = "[{index}] email={0}, password={1} -> 400")
  @MethodSource("invalidLoginRequests")
  void invalidRequestReturnsBadRequestWithoutCallingUseCase(String email, String password)
      throws Exception {
    mockMvc
        .perform(
            post(LOGIN_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LoginRequestBody(email, password))))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(loginUseCase);
  }

  @Test
  void invalidCredentialsFromUseCaseReturnsUnauthorizedProblemDetail() throws Exception {
    when(loginUseCase.login(any())).thenThrow(new AuthException(AuthErrorCode.INVALID_CREDENTIALS));

    mockMvc
        .perform(
            post(LOGIN_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        new LoginRequestBody("user@example.com", "raw-password"))))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
  }

  // @NotBlank와 @Email validation 실패 케이스.
  private static Stream<Arguments> invalidLoginRequests() {
    return Stream.of(
        Arguments.of(null, "raw-password"),
        Arguments.of("", "raw-password"),
        Arguments.of("   ", "raw-password"),
        Arguments.of("not-an-email", "raw-password"),
        Arguments.of("user@example.com", null),
        Arguments.of("user@example.com", ""),
        Arguments.of("user@example.com", "   "));
  }

  private record LoginRequestBody(String email, String password) {}
}
