package com.myshelf.auth.adapter.in.web;

import java.time.Instant;

public record RefreshResponse(String AccessToken, Instant accessTokenExpiresAt) {}
