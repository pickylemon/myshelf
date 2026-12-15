package com.myshelf.auth.adapter.in.web;

import com.myshelf.auth.application.model.LoginResult;
import com.myshelf.auth.application.port.in.LoginCommand;
import com.myshelf.auth.application.port.in.LoginUseCase;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/auth")
public class LoginController {
  private final LoginUseCase loginUseCase;
  private final Clock clock;

  @PostMapping("/login")
  public ResponseEntity<LoginResponse> login(@RequestBody @Valid LoginRequest loginRequest) {
    LoginCommand loginCommand = loginRequest.toCommand();
    LoginResult loginResult = loginUseCase.login(loginCommand);

    ResponseCookie refreshCookie =
        ResponseCookie.from("myshelf_refresh", loginResult.refreshToken())
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth")
            .maxAge(Duration.between(clock.instant(), loginResult.sessionExpiresAt()))
            .build();

    LoginResponse response =
        new LoginResponse(
            loginResult.accessToken().accessToken(), loginResult.accessToken().expiresAt());
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
        .body(response);
  }
}
