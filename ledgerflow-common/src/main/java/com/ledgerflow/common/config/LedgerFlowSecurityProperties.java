package com.ledgerflow.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param jwt           HS256 secret shared by all services (the account service issues tokens, all services verify)
 * @param internalToken shared secret for service-to-service calls on {@code /internal/**}
 */
@ConfigurationProperties(prefix = "ledgerflow.security")
public record LedgerFlowSecurityProperties(Jwt jwt, String internalToken) {
    public record Jwt(String secret, long expirationSeconds) {
    }
}
