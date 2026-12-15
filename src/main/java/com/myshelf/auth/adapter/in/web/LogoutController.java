package com.myshelf.auth.adapter.in.web;

import com.myshelf.auth.application.port.in.LogoutUseCase;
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
public class LogoutController {
  private final LogoutUseCase logoutUseCase;

  @PostMapping("/logout")
  public ResponseEntity<Void> logout(
      @CookieValue(name = "myshelf_refresh", required = false) String refreshToken) {
    if (refreshToken != null) {
      logoutUseCase.logout(refreshToken);
    }

    ResponseCookie expiredCookie =
        ResponseCookie.from("myshelf_refresh", "")
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth")
            .maxAge(0)
            .build();

    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, expiredCookie.toString())
        .build();
  }
}
