package com.myshelf.auth.application.port.in;

import com.myshelf.auth.application.model.RefreshResult;

public interface RefreshUseCase {
  RefreshResult refresh(String refreshToken);
}
