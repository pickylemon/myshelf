package com.myshelf.auth.adapter.in.web;

import com.myshelf.auth.application.model.RefreshResult;
import com.myshelf.auth.application.port.in.RefreshUseCase;
import com.myshelf.auth.error.AuthErrorCode;
import com.myshelf.auth.exception.AuthException;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/auth")
public class RefreshController {
  private final RefreshUseCase refreshUseCase;
  private final Clock clock;

  @PostMapping("/refresh")
  public ResponseEntity<RefreshResponse> refreshAccessToken(
      @CookieValue(name = "myshelf_refresh", required = false) String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      throw new AuthException(AuthErrorCode.REFRESH_AUTHENTICATION_FAILED);
    }
    RefreshResult refreshResult = refreshUseCase.refresh(refreshToken);

    ResponseCookie refreshCookie =
        ResponseCookie.from("myshelf_refresh", refreshResult.refreshToken())
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth")
            .maxAge(Duration.between(clock.instant(), refreshResult.sessionExpiresAt()))
            .build();

    RefreshResponse response =
        new RefreshResponse(
            refreshResult.accessToken().accessToken(), refreshResult.accessToken().expiresAt());

    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
        .body(response);
  }
}
