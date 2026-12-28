package com.myshelf.auth.application.model;

import java.time.Instant;

public record RefreshResult(
    IssuedAccessToken accessToken, String refreshToken, Instant sessionExpiresAt) {}
