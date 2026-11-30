package com.ledgerflow.transfer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "ledgerflow.transfer")
public record TransferProperties(
        @DefaultValue("Asia/Shanghai") String businessZone,
        @DefaultValue("3600") long idempotencyTtlSeconds,
        @DefaultValue AccountService accountService,
        @DefaultValue Recovery recovery
) {
    public record AccountService(
            @DefaultValue("http://localhost:8081") String baseUrl,
            @DefaultValue("1000") int connectTimeoutMs,
            @DefaultValue("3000") int readTimeoutMs
    ) {
    }

    /**
     * @param staleSeconds a PENDING order untouched for this long is checked by the recovery job
     * @param maxDispatch  total command dispatches (first + re-dispatches) before the order goes to MANUAL_REVIEW
     */
    public record Recovery(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("30000") long intervalMs,
            @DefaultValue("60") long staleSeconds,
            @DefaultValue("3") int maxDispatch,
            @DefaultValue("100") int batchSize
    ) {
    }
}
