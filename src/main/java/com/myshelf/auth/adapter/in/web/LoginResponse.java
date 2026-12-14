package com.myshelf.auth.adapter.in.web;

import java.time.Instant;

public record LoginResponse(String accessToken, Instant accessTokenExpiresAt) {}
