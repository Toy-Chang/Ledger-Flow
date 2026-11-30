package com.ledgerflow.transfer.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.common.event.TransferResultEvent;
import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.common.security.CurrentUser;
import com.ledgerflow.common.security.JwtTokenProvider;
import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.outbox.MessagePublisher;
import com.ledgerflow.messaging.outbox.OutboxRelay;
import com.ledgerflow.transfer.client.AccountLedgerClient;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.messaging.TransferResultHandler;
import com.ledgerflow.transfer.reconciliation.ReconciliationService;
import com.ledgerflow.transfer.recovery.TransferRecoveryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Transfer Service against real MySQL and Redis. The account service is replaced by a mocked
 * {@link AccountLedgerClient}; RocketMQ is replaced by a recording publisher.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "ledgerflow.messaging.rocketmq.enabled=false",
        "ledgerflow.messaging.outbox.relay-enabled=false",
        "ledgerflow.transfer.recovery.enabled=false",
        "ledgerflow.transfer.recovery.stale-seconds=0",
        "ledgerflow.security.jwt.secret=integration_test_secret_that_is_long_enough_32",
        "ledgerflow.security.internal-token=integration-internal-token"
})
@Import(TransferFlowIT.TestMessaging.class)
class TransferFlowIT {
    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36").withDatabaseName("ledgerflow_transfer");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean
    AccountLedgerClient ledgerClient;

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider jwt;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransferOrderMapper orderMapper;
    @Autowired TransferResultHandler resultHandler;
    @Autowired OutboxRelay relay;
    @Autowired RecordingPublisher publisher;
    @Autowired TransferRecoveryService recovery;
    @Autowired ReconciliationService reconciliation;

    @TestConfiguration
    static class TestMessaging {
        @Bean
        @Primary
        RecordingPublisher recordingPublisher() {
            return new RecordingPublisher();
        }
    }

    static class RecordingPublisher implements MessagePublisher {
        final List<OutboxEvent> published = new CopyOnWriteArrayList<>();
        volatile boolean fail;

        @Override
        public void publish(OutboxEvent event) {
            if (fail) {
                throw new IllegalStateException("simulated broker failure");
            }
            published.add(event);
        }
    }

    @Test
    void createIsIdempotentAndWritesOneOutboxCommand() throws Exception {
        String token = token(1001L, "ROLE_USER");
        String body = "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":10.00,\"requestId\":\"req-idem-1\"}";
        String first = mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String transferNo = objectMapper.readTree(first).at("/data/transferNo").asText();

        mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.transferNo").value(transferNo));
        mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":11.00,\"requestId\":\"req-idem-1\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(6002));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE message_key = ?", Integer.class, transferNo))
                .isEqualTo(1);
    }

    @Test
    void invalidRequestsAreRejectedBeforeAnOrderExists() throws Exception {
        String token = token(1002L, "ROLE_USER");
        for (String body : List.of(
                "{\"fromAccountId\":1,\"toAccountId\":1,\"amount\":1.00,\"requestId\":\"r1\"}",
                "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":0,\"requestId\":\"r2\"}",
                "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1.001,\"requestId\":\"r3\"}")) {
            mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/transfers")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/transfers/recovery").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void lateOrContradictingResultsDoNotChangeTerminalState() throws Exception {
        String no = createOrder(1003L, "req-order-1");
        resultHandler.handle(result(no, TransferResultEvent.POSTED));
        resultHandler.handle(result(no, TransferResultEvent.REJECTED));
        resultHandler.handle(result(no, TransferResultEvent.POSTED));

        assertThat(orderMapper.selectByTransferNo(no).getStatus()).isEqualTo(TransferStatus.SUCCEEDED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transfer_status_history WHERE transfer_no = ?", Integer.class, no))
                .isEqualTo(2);
    }

    @Test
    void relayRetriesAfterBrokerFailure() throws Exception {
        String no = createOrder(1004L, "req-relay-1");
        publisher.fail = true;
        relay.relayOnce();
        assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE message_key = ?", Integer.class, no))
                .isEqualTo(1);
        publisher.fail = false;
        jdbc.update("UPDATE outbox_events SET next_attempt_at = ? WHERE message_key = ?", LocalDateTime.now().minusSeconds(1), no);
        relay.relayOnce();
        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE message_key = ?", String.class, no))
                .isEqualTo("SENT");
    }

    @Test
    void recoveryQueriesBackThenRedispatchesThenEscalates() throws Exception {
        String posted = createOrder(1005L, "req-rec-1");
        String lost = createOrder(1005L, "req-rec-2");
        when(ledgerClient.findPosting(posted)).thenReturn(Optional.of(posting(posted, PostingView.POSTED)));
        when(ledgerClient.findPosting(lost)).thenReturn(Optional.empty());

        recovery.recoverOnce();
        assertThat(orderMapper.selectByTransferNo(posted).getStatus()).isEqualTo(TransferStatus.SUCCEEDED);
        assertThat(orderMapper.selectByTransferNo(lost).getDispatchCount()).isEqualTo(2);

        recovery.recoverOnce();
        recovery.recoverOnce();
        assertThat(orderMapper.selectByTransferNo(lost).getStatus()).isEqualTo(TransferStatus.MANUAL_REVIEW);
    }

    @Test
    void reconciliationAutoSyncsSafeMismatchAndRecordsMissingPosting() throws Exception {
        String pending = createOrder(1006L, "req-recon-1");
        String succeeded = createOrder(1006L, "req-recon-2");
        resultHandler.handle(result(succeeded, TransferResultEvent.POSTED));
        var date = orderMapper.selectByTransferNo(pending).getBusinessDate();
        when(ledgerClient.postings(any(), anyLong(), anyInt()))
                .thenReturn(List.of(posting(pending, PostingView.POSTED)));
        when(ledgerClient.integrity()).thenReturn(new LedgerIntegrityReport(LocalDateTime.now(), 0, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of()));

        var batch = reconciliation.run(date, "it");

        assertThat(batch.getStatus()).isEqualTo("COMPLETED");
        assertThat(orderMapper.selectByTransferNo(pending).getStatus()).isEqualTo(TransferStatus.SUCCEEDED);
        assertThat(jdbc.queryForObject("SELECT type FROM recon_discrepancies WHERE ref_key = ?", String.class, succeeded))
                .isEqualTo("MISSING_POSTING");
        reconciliation.run(date, "it");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recon_discrepancies WHERE ref_key = ?", Integer.class, succeeded))
                .as("re-running the same date does not duplicate discrepancies").isEqualTo(1);
    }

    private String createOrder(long userId, String requestId) throws Exception {
        String body = mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + token(userId, "ROLE_USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":10.00,\"requestId\":\"" + requestId + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).at("/data/transferNo").asText();
    }

    private String result(String no, String result) throws Exception {
        return objectMapper.writeValueAsString(new TransferResultEvent(UUID.randomUUID().toString(), no, result,
                TransferResultEvent.REJECTED.equals(result) ? "INSUFFICIENT_BALANCE" : null, null, Instant.now()));
    }

    private PostingView posting(String no, String status) {
        var order = orderMapper.selectByTransferNo(no);
        return new PostingView(order.getId(), no, 1L, 2L, new BigDecimal("10.00"), status, null, null,
                order.getBusinessDate(), LocalDateTime.now(), null);
    }

    private String token(long userId, String role) {
        return jwt.generateToken(new CurrentUser(userId, "user" + userId, "", List.of(role),
                List.of(new SimpleGrantedAuthority(role))));
    }
}
