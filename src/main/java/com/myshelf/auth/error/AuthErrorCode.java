package com.myshelf.auth.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuthErrorCode {
  INVALID_CREDENTIALS("INVALID_CREDENTIALS", "잘못된 로그인 정보"),
  REFRESH_AUTHENTICATION_FAILED("REFRESH_AUTHENTICATION_FAILED", "인증 세션을 갱신할 수 없음");

  private final String code;
  private final String message;
}
