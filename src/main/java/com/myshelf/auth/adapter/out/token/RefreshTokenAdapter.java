package com.myshelf.auth.adapter.out.token;

import com.myshelf.auth.application.model.IssuedRefreshToken;
import com.myshelf.auth.application.port.out.RefreshTokenPort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenAdapter implements RefreshTokenPort {
  private static final int TOKEN_BYTE_LENGTH = 32;
  private final SecureRandom secureRandom = new SecureRandom();

  @Override
  public IssuedRefreshToken issue() {
    String token = generateToken();
    return new IssuedRefreshToken(token, hash(token));
  }

  @Override
  public String hash(String token) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");

      byte[] hashed = digest.digest(token.getBytes(StandardCharsets.UTF_8));

      return HexFormat.of().formatHex(hashed);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private String generateToken() {
    byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
    secureRandom.nextBytes(bytes);

    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
