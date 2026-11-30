package com.ledgerflow.transfer.service;

import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.domain.TransferStatusHistory;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.mapper.TransferStatusHistoryMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies status transitions with compare-and-set on the current status and records history in the same
 * transaction. Concurrent or repeated callers cannot move an order twice or move it out of a terminal state.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransferStateMachine {
    private static final int MAX_CAS_ATTEMPTS = 3;

    private final TransferOrderMapper orderMapper;
    private final TransferStatusHistoryMapper historyMapper;
    private final MeterRegistry meterRegistry;

    public record Transition(boolean changed, TransferStatus current) {
    }

    @Transactional
    public Transition transit(String transferNo, TransferStatus target, String failCode, String failReason, String reason) {
        for (int attempt = 0; attempt < MAX_CAS_ATTEMPTS; attempt++) {
            TransferOrder order = orderMapper.selectByTransferNo(transferNo);
            if (order == null) {
                throw new IllegalStateException("transfer order not found transferNo=" + transferNo);
            }
            TransferStatus current = order.getStatus();
            if (!current.canTransitTo(target)) {
                return new Transition(false, current);
            }
            LocalDateTime now = LocalDateTime.now();
            int updated = orderMapper.compareAndSetStatus(transferNo, current.name(), target.name(), failCode,
                    failReason, target.isTerminal() ? now : null, now);
            if (updated == 1) {
                TransferStatusHistory history = new TransferStatusHistory();
                history.setTransferNo(transferNo);
                history.setFromStatus(current.name());
                history.setToStatus(target.name());
                history.setReason(reason);
                history.setTraceId(TraceContext.get());
                history.setCreatedAt(now);
                historyMapper.insert(history);
                meterRegistry.counter("ledgerflow.transfers.transitions", "to", target.name()).increment();
                log.info("Transfer status {} -> {} transferNo={} reason={}", current, target, transferNo, reason);
                return new Transition(true, target);
            }
        }
        TransferOrder latest = orderMapper.selectByTransferNo(transferNo);
        return new Transition(false, latest.getStatus());
    }
}
