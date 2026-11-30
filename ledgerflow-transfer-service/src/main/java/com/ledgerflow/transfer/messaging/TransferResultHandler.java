package com.ledgerflow.transfer.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.common.event.TransferResultEvent;
import com.ledgerflow.messaging.consume.MessageHandler;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.service.TransferStateMachine;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Applies posting results. Order of arrival does not matter: the state machine only allows
 * PENDING/MANUAL_REVIEW -> SUCCEEDED/FAILED, so a late duplicate or a contradicting result after a terminal
 * state changes nothing; a contradiction is logged and counted, and reconciliation records it.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransferResultHandler implements MessageHandler {
    public static final String CONSUMER_GROUP = "ledgerflow-transfer-result";

    private final ObjectMapper objectMapper;
    private final TransferStateMachine stateMachine;
    private final MeterRegistry meterRegistry;

    @Override
    public void handle(String payload) throws Exception {
        TransferResultEvent event = objectMapper.readValue(payload, TransferResultEvent.class);
        TransferStatus target = TransferResultEvent.POSTED.equals(event.result()) ? TransferStatus.SUCCEEDED : TransferStatus.FAILED;
        TransferStateMachine.Transition transition = stateMachine.transit(event.transferNo(), target,
                event.rejectCode(), event.rejectReason(), "ledger result " + event.result());
        if (!transition.changed() && transition.current() != target) {
            meterRegistry.counter("ledgerflow.transfers.result.conflicts").increment();
            log.error("Result conflicts with order state transferNo={} result={} current={}", event.transferNo(),
                    event.result(), transition.current());
        }
    }
}
