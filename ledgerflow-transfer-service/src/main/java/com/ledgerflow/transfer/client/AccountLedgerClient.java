package com.ledgerflow.transfer.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.config.LedgerFlowSecurityProperties;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.InternalHeaders;
import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.common.internal.ReversalRequest;
import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.transfer.config.TransferProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Read/compensation calls to the Account Service internal API. Never touches the account database directly.
 * Network failures and 5xx become {@link ErrorCode#DEPENDENCY_UNAVAILABLE}; callers treat that as "unknown,
 * try later", never as a business answer.
 */
@Slf4j
@Component
public class AccountLedgerClient {
    private static final ParameterizedTypeReference<ApiResponse<PostingView>> POSTING = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<ApiResponse<List<PostingView>>> POSTINGS =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<LedgerIntegrityReport>> INTEGRITY =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public AccountLedgerClient(RestClient.Builder builder, TransferProperties properties,
                               LedgerFlowSecurityProperties securityProperties, ObjectMapper objectMapper) {
        TransferProperties.AccountService config = properties.accountService();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.connectTimeoutMs())).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(config.readTimeoutMs()));
        this.restClient = builder.baseUrl(config.baseUrl())
                .requestFactory(factory)
                .defaultHeader(InternalHeaders.INTERNAL_TOKEN, securityProperties.internalToken())
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().set(TraceContext.HEADER, TraceContext.getOrCreate());
                    return execution.execute(request, body);
                })
                .build();
        this.objectMapper = objectMapper;
    }

    public Optional<PostingView> findPosting(String transferNo) {
        try {
            return Optional.ofNullable(call(() -> restClient.get().uri("/internal/v1/postings/{no}", transferNo)
                    .retrieve().body(POSTING)).data());
        } catch (HttpStatusCodeException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw translate(ex);
        }
    }

    public List<PostingView> postings(LocalDate businessDate, long afterId, int limit) {
        return wrap(() -> restClient.get()
                .uri(b -> b.path("/internal/v1/postings").queryParam("businessDate", businessDate)
                        .queryParam("afterId", afterId).queryParam("limit", limit).build())
                .retrieve().body(POSTINGS)).data();
    }

    public LedgerIntegrityReport integrity() {
        return wrap(() -> restClient.get().uri("/internal/v1/ledger/integrity").retrieve().body(INTEGRITY)).data();
    }

    public PostingView reverse(String transferNo, ReversalRequest request) {
        return wrap(() -> restClient.post().uri("/internal/v1/postings/{no}/reversal", transferNo)
                .body(request).retrieve().body(POSTING)).data();
    }

    /** Fences a transfer on the ledger: records it as REJECTED if it was never posted; returns what exists. */
    public PostingView cancel(TransferCommandEvent command) {
        return wrap(() -> restClient.post().uri("/internal/v1/postings/{no}/cancellation", command.transferNo())
                .body(command).retrieve().body(POSTING)).data();
    }

    private <T> T wrap(java.util.function.Supplier<T> call) {
        try {
            return call(call);
        } catch (HttpStatusCodeException ex) {
            throw translate(ex);
        }
    }

    private <T> T call(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (ResourceAccessException ex) {
            log.warn("Account service unreachable: {}", ex.getMessage());
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE, "account service unreachable");
        }
    }

    private RuntimeException translate(HttpStatusCodeException ex) {
        if (ex.getStatusCode().is5xxServerError()) {
            return new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE, "account service error " + ex.getStatusCode());
        }
        String message = ex.getStatusText();
        try {
            ApiResponse<?> body = objectMapper.readValue(ex.getResponseBodyAsByteArray(), ApiResponse.class);
            message = body.message();
        } catch (Exception ignored) {
            // keep status text
        }
        return new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED, "account service refused: " + message);
    }
}
