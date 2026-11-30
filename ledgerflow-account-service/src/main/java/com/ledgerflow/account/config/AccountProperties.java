package com.ledgerflow.account.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ledgerflow.account")
public record AccountProperties(Idempotency idempotency, Cache cache) {
    public record Idempotency(long ttlSeconds) {
    }

    public record Cache(long accountTtlSeconds, long nullTtlSeconds) {
    }
}
