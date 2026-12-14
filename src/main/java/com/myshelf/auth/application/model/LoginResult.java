package com.myshelf.auth.application.model;

import java.time.Instant;

public record LoginResult(
    IssuedAccessToken accessToken, String refreshToken, Instant sessionExpiresAt) {}
