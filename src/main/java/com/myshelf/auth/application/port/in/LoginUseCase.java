package com.myshelf.auth.application.port.in;

import com.myshelf.auth.application.model.LoginResult;

public interface LoginUseCase {
  LoginResult login(LoginCommand loginCommand);
}
