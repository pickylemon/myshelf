package com.myshelf.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.myshelf.user.adapter.out.persistence.UserPersistenceAdapter;
import com.myshelf.user.domain.User;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthSessionIntegrationTest {

  private static final String LOGIN_URL = "/api/auth/login";
  private static final String REFRESH_URL = "/api/auth/refresh";
  private static final String LOGOUT_URL = "/api/auth/logout";
  private static final String COOKIE_NAME = "myshelf_refresh";
  private static final String PASSWORD = "Abcdefg1!";

  @Autowired MockMvc mockMvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired UserPersistenceAdapter userPersistenceAdapter;
  @Autowired PasswordEncoder passwordEncoder;
  @Autowired JdbcTemplate jdbcTemplate;

  @Value("${auth.browser.allowed-origin}")
  String allowedOrigin;

  private final UUID userId = UUID.randomUUID();

  @AfterEach
  void cleanUp() {
    jdbcTemplate.update("delete from users where id = ?", userId);
  }

  @Test
  void 갱신하면_쿠키가_교체되고_이전_쿠키는_다시_사용할_수_없다() throws Exception {
    Cookie firstCookie = login();
    Cookie rotatedCookie =
        refreshCookieFrom(
            sessionPost(REFRESH_URL, firstCookie)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.accessTokenExpiresAt").isNotEmpty()));

    assertThat(rotatedCookie.getValue()).isNotEqualTo(firstCookie.getValue());

    sessionPost(REFRESH_URL, firstCookie)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("REFRESH_AUTHENTICATION_FAILED"));
  }

  @Test
  void 로그아웃하면_쿠키가_만료되고_해당_세션의_갱신이_거절된다() throws Exception {
    Cookie cookie = login();

    sessionPost(LOGOUT_URL, cookie)
        .andExpect(status().isNoContent())
        .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

    sessionPost(REFRESH_URL, cookie)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("REFRESH_AUTHENTICATION_FAILED"));
  }

  @Test
  void 같은_쿠키로_동시에_갱신하면_한_요청만_성공한다() throws Exception {
    Cookie cookie = login();
    CountDownLatch requestsReady = new CountDownLatch(2);
    CountDownLatch startRequests = new CountDownLatch(1);
    Callable<Integer> refresh =
        () -> {
          requestsReady.countDown();
          assertThat(startRequests.await(5, TimeUnit.SECONDS)).isTrue();
          return sessionPost(REFRESH_URL, cookie).andReturn().getResponse().getStatus();
        };

    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      Future<Integer> first = executor.submit(refresh);
      Future<Integer> second = executor.submit(refresh);
      try {
        assertThat(requestsReady.await(5, TimeUnit.SECONDS)).isTrue();
      } finally {
        startRequests.countDown();
      }
      assertThat(new int[] {first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
          .containsExactlyInAnyOrder(HttpStatus.OK.value(), HttpStatus.UNAUTHORIZED.value());
    }

    Long unusedTokenCount =
        jdbcTemplate.queryForObject(
            """
            select count(*)
            from refresh_tokens t
            join auth_sessions s on s.id = t.auth_session_id
            where s.user_id = ? and t.used_at is null
            """,
            Long.class,
            userId);
    assertThat(unusedTokenCount).isEqualTo(1L);
  }

  private Cookie login() throws Exception {
    String email = "auth-session-" + userId + "@example.com";
    userPersistenceAdapter.save(new User(userId, email, passwordEncoder.encode(PASSWORD)));

    return refreshCookieFrom(
        mockMvc
            .perform(
                post(LOGIN_URL)
                    .secure(true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        objectMapper.writeValueAsString(new LoginRequestBody(email, PASSWORD))))
            .andExpect(status().isOk()));
  }

  private ResultActions sessionPost(String url, Cookie refreshCookie) throws Exception {
    return mockMvc.perform(
        post(url)
            .secure(true)
            .header(HttpHeaders.ORIGIN, allowedOrigin)
            .header("X-MyShelf-Request", "browser")
            .cookie(new Cookie(COOKIE_NAME, refreshCookie.getValue())));
  }

  private Cookie refreshCookieFrom(ResultActions result) {
    String setCookie = result.andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
    assertThat(setCookie).startsWith(COOKIE_NAME + "=");
    return MockCookie.parse(setCookie);
  }

  private record LoginRequestBody(String email, String password) {}
}
