package com.myshelf.auth.application.model;

import java.time.Instant;

public record IssuedAccessToken(String accessToken, Instant expiresAt) {}
