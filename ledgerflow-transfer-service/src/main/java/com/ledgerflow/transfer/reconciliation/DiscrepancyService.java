package com.ledgerflow.transfer.reconciliation;

import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.common.internal.ReversalRequest;
import com.ledgerflow.transfer.client.AccountLedgerClient;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.service.TransferStateMachine;
import java.time.LocalDateTime;
import java.util.EnumSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Operator handling of discrepancies. Balances are never edited directly: the only money-moving action is a
 * ledger reversal, which the account service allows once per transfer. Every action is recorded on the
 * discrepancy (who, when, what, note) and the optimistic version stops two operators handling it twice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DiscrepancyService {
    private final ReconDiscrepancyMapper discrepancyMapper;
    private final TransferOrderMapper orderMapper;
    private final AccountLedgerClient ledgerClient;
    private final TransferStateMachine stateMachine;

    public enum Action {
        /** Re-read the ledger and move a non-terminal order to the ledger's final answer. */
        SYNC_STATUS,
        /** Reverse a posting that has no valid order (order missing or FAILED). */
        REVERSE_POSTING,
        /** Close after offline investigation; a note is required. */
        CLOSE
    }

    public ReconDiscrepancy resolve(Long id, Action action, String note, String operator) {
        ReconDiscrepancy d = discrepancyMapper.selectById(id);
        if (d == null) {
            throw new BusinessException(ErrorCode.DISCREPANCY_NOT_FOUND);
        }
        if (!ReconDiscrepancy.OPEN.equals(d.getStatus())) {
            throw new BusinessException(ErrorCode.DISCREPANCY_ALREADY_HANDLED);
        }
        String resolution = switch (action) {
            case SYNC_STATUS -> syncStatus(d);
            case REVERSE_POSTING -> reverse(d, note, operator);
            case CLOSE -> {
                if (note == null || note.isBlank()) {
                    throw new BusinessException(ErrorCode.INVALID_PARAMETER, "note is required to close a discrepancy");
                }
                yield "MANUAL_CLOSED";
            }
        };
        LocalDateTime now = LocalDateTime.now();
        d.setStatus(ReconDiscrepancy.RESOLVED);
        d.setResolution(resolution);
        d.setHandledBy(operator);
        d.setHandledAt(now);
        d.setNote(note);
        d.setUpdatedAt(now);
        if (discrepancyMapper.updateById(d) != 1) {
            throw new BusinessException(ErrorCode.DISCREPANCY_ALREADY_HANDLED);
        }
        log.warn("Discrepancy resolved id={} type={} ref={} action={} by={}", id, d.getType(), d.getRefKey(), action, operator);
        return d;
    }

    private String syncStatus(ReconDiscrepancy d) {
        if (!EnumSet.of(DiscrepancyType.STATUS_MISMATCH, DiscrepancyType.MISSING_POSTING).contains(d.getType())) {
            throw new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED);
        }
        PostingView posting = ledgerClient.findPosting(d.getRefKey())
                .orElseThrow(() -> new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED, "ledger has no posting yet"));
        TransferStatus target = switch (posting.status()) {
            case PostingView.POSTED -> TransferStatus.SUCCEEDED;
            case PostingView.REJECTED -> TransferStatus.FAILED;
            default -> throw new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED, "posting is " + posting.status());
        };
        TransferStateMachine.Transition t = stateMachine.transit(d.getRefKey(), target, posting.rejectCode(),
                posting.rejectReason(), "reconciliation operator sync");
        if (!t.changed() && t.current() != target) {
            throw new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED,
                    "order is " + t.current() + " and cannot become " + target);
        }
        return "SYNC_STATUS";
    }

    private String reverse(ReconDiscrepancy d, String note, String operator) {
        if (!EnumSet.of(DiscrepancyType.STATUS_MISMATCH, DiscrepancyType.POSTING_WITHOUT_ORDER).contains(d.getType())) {
            throw new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED);
        }
        TransferOrder order = orderMapper.selectByTransferNo(d.getRefKey());
        if (order != null && order.getStatus() != TransferStatus.FAILED) {
            // A SUCCEEDED or still-open order legitimately owns the posting.
            throw new BusinessException(ErrorCode.RECON_ACTION_NOT_ALLOWED, "order is " + order.getStatus());
        }
        String reason = note == null || note.isBlank() ? "reconciliation discrepancy " + d.getId() : note;
        // Fixed requestId per discrepancy: a repeated click returns the same reversal instead of a second one.
        ledgerClient.reverse(d.getRefKey(), new ReversalRequest("RECON-" + d.getId(), operator, reason));
        return "REVERSED";
    }
}
