package com.ledgerflow.account.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.account.dto.request.RegisterRequest;
import com.ledgerflow.account.entity.Role;
import com.ledgerflow.account.entity.User;
import com.ledgerflow.account.entity.UserRole;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.account.mapper.RoleMapper;
import com.ledgerflow.account.mapper.UserMapper;
import com.ledgerflow.account.mapper.UserRoleMapper;
import com.ledgerflow.common.security.JwtTokenProvider;
import com.ledgerflow.account.service.impl.AuthServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {
    @Mock
    private UserMapper userMapper;
    @Mock
    private RoleMapper roleMapper;
    @Mock
    private UserRoleMapper userRoleMapper;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuthenticationManager authenticationManager;
    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AuthServiceImpl(userMapper, roleMapper, userRoleMapper, passwordEncoder, authenticationManager, jwtTokenProvider);
    }

    @Test
    void registerSuccess() {
        when(userMapper.selectOne(any())).thenReturn(null);
        when(passwordEncoder.encode("password123")).thenReturn("hashed");
        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(1L);
            return 1;
        });
        Role role = new Role();
        role.setId(10L);
        role.setRoleCode("ROLE_USER");
        when(roleMapper.selectOne(any())).thenReturn(role);

        var response = service.register(new RegisterRequest("alice", "password123", "alice@example.com"));

        assertEquals("alice", response.username());
        assertEquals("ROLE_USER", response.roles().get(0));
        verify(userRoleMapper).insert(any(UserRole.class));
    }

    @Test
    void duplicateUsernameThrowsBusinessException() {
        when(userMapper.selectOne(any())).thenReturn(new User());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.register(new RegisterRequest("alice", "password123", "alice@example.com")));

        assertEquals(ErrorCode.USERNAME_ALREADY_EXISTS, ex.getErrorCode());
    }
}
