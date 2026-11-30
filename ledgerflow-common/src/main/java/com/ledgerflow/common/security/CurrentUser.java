package com.ledgerflow.common.security;

import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public record CurrentUser(
        Long id,
        String username,
        String password,
        List<String> roles,
        Collection<? extends GrantedAuthority> authorities
) implements UserDetails {
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    public boolean isAdmin() {
        return roles != null && roles.contains(ROLE_ADMIN);
    }
}
