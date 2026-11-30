package com.ledgerflow.account.service;

import com.ledgerflow.account.dto.request.LoginRequest;
import com.ledgerflow.account.dto.request.RegisterRequest;
import com.ledgerflow.account.dto.response.TokenResponse;
import com.ledgerflow.account.dto.response.UserResponse;
import com.ledgerflow.common.security.CurrentUser;

public interface AuthService {
    UserResponse register(RegisterRequest request);

    TokenResponse login(LoginRequest request);

    UserResponse currentUser(CurrentUser currentUser);
}
