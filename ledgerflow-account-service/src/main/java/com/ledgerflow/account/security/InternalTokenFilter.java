package com.ledgerflow.account.security;

import com.ledgerflow.common.config.LedgerFlowSecurityProperties;
import com.ledgerflow.common.internal.InternalHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates service-to-service calls on {@code /internal/**} with a shared token. A user JWT never grants
 * ROLE_INTERNAL, so end users cannot reach these endpoints even with a valid login. Not a {@code @Component}:
 * it is only added to the security chain, not to the servlet filter chain.
 */
public class InternalTokenFilter extends OncePerRequestFilter {
    public static final String ROLE_INTERNAL = "ROLE_INTERNAL";

    private final byte[] expected;

    public InternalTokenFilter(LedgerFlowSecurityProperties properties) {
        String token = properties.internalToken();
        if (token == null || token.length() < 16) {
            throw new IllegalStateException("ledgerflow.security.internal-token must be at least 16 characters");
        }
        this.expected = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        String presented = request.getHeader(InternalHeaders.INTERNAL_TOKEN);
        if (presented != null && MessageDigest.isEqual(expected, presented.getBytes(StandardCharsets.UTF_8))) {
            var authorities = List.of(new SimpleGrantedAuthority(ROLE_INTERNAL));
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("internal-service", null, authorities));
        }
        chain.doFilter(request, response);
    }
}
