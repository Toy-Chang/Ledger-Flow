package com.ledgerflow.transfer.recovery;

import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.transfer.client.AccountLedgerClient;
import com.ledgerflow.transfer.config.TransferProperties;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.service.TransferService;
import com.ledgerflow.transfer.service.TransferStateMachine;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Drives stuck transfers to a definite state. For each PENDING order that has not changed for staleSeconds:
 * ask the ledger first (query-back); only if no posting exists re-dispatch the command; after maxDispatch
 * dispatches move the order to MANUAL_REVIEW. If the account service is unreachable nothing is changed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TransferRecoveryService {
    private final TransferOrderMapper orderMapper;
    private final AccountLedgerClient ledgerClient;
    private final TransferStateMachine stateMachine;
    private final TransferService transferService;
    private final TransactionTemplate transactionTemplate;
    private final TransferProperties properties;

    public enum Action { APPLIED_RESULT, REDISPATCHED, MANUAL_REVIEW, SKIPPED, CANCELLED, NO_POSTING }

    public record RecoveryReport(int scanned, int applied, int redispatched, int manualReview, int skipped) {
    }

    @Scheduled(fixedDelayString = "${ledgerflow.transfer.recovery.interval-ms:30000}", initialDelay = 15000)
    public void scheduledRecovery() {
        if (properties.recovery().enabled()) {
            RecoveryReport report = recoverOnce();
            if (report.scanned() > 0) {
                log.info("Transfer recovery {}", report);
            }
        }
    }

    public RecoveryReport recoverOnce() {
        TransferProperties.Recovery config = properties.recovery();
        List<TransferOrder> stale = orderMapper.selectStalePending(
                LocalDateTime.now().minusSeconds(config.staleSeconds()), config.batchSize());
        int applied = 0;
        int redispatched = 0;
        int manual = 0;
        int skipped = 0;
        for (TransferOrder order : stale) {
            Action action;
            try {
                action = recover(order);
            } catch (BusinessException ex) {
                if (ex.getErrorCode() != ErrorCode.DEPENDENCY_UNAVAILABLE) {
                    throw ex;
                }
                // Unknown state: do not guess. Stop this round; the next round tries again.
                skipped += stale.size() - (applied + redispatched + manual + skipped);
                break;
            }
            switch (action) {
                case APPLIED_RESULT -> applied++;
                case REDISPATCHED -> redispatched++;
                case MANUAL_REVIEW -> manual++;
                default -> skipped++;
            }
        }
        return new RecoveryReport(stale.size(), applied, redispatched, manual, skipped);
    }

    Action recover(TransferOrder order) {
        Optional<PostingView> posting = ledgerClient.findPosting(order.getTransferNo());
        if (posting.isPresent()) {
            return applyPosting(order.getTransferNo(), posting.get(), "recovery query-back");
        }
        if (order.getDispatchCount() < properties.recovery().maxDispatch()) {
            Boolean claimed = transactionTemplate.execute(status -> {
                // CAS on dispatch_count: two recovery instances cannot both re-dispatch the same round.
                if (orderMapper.claimRedispatch(order.getTransferNo(), order.getDispatchCount(), LocalDateTime.now()) != 1) {
                    return false;
                }
                transferService.enqueueCommand(order);
                return true;
            });
            if (Boolean.TRUE.equals(claimed)) {
                log.warn("Transfer re-dispatched transferNo={} dispatch={}", order.getTransferNo(), order.getDispatchCount() + 1);
                return Action.REDISPATCHED;
            }
            return Action.SKIPPED;
        }
        stateMachine.transit(order.getTransferNo(), TransferStatus.MANUAL_REVIEW, "RECOVERY_EXHAUSTED",
                "no ledger posting after " + order.getDispatchCount() + " dispatches", "recovery exhausted");
        return Action.MANUAL_REVIEW;
    }

    /** Operator: re-check a MANUAL_REVIEW order against the ledger. */
    public Action recheck(String transferNo) {
        TransferOrder order = requireOrder(transferNo);
        return ledgerClient.findPosting(transferNo)
                .map(p -> applyPosting(order.getTransferNo(), p, "operator recheck"))
                .orElse(Action.NO_POSTING);
    }

    /**
     * Operator: give up on a MANUAL_REVIEW order. The ledger is fenced first (a REJECTED posting is written if
     * none exists), so a command still in flight can no longer move money; then the fenced result is applied.
     */
    public Action cancel(String transferNo) {
        TransferOrder order = requireOrder(transferNo);
        if (order.getStatus() != TransferStatus.MANUAL_REVIEW) {
            throw new BusinessException(ErrorCode.ILLEGAL_STATE_TRANSITION, "only MANUAL_REVIEW transfers can be cancelled");
        }
        PostingView fenced = ledgerClient.cancel(transferService.toCommand(order, "cancel-" + transferNo));
        Action action = applyPosting(transferNo, fenced, "operator cancel");
        return PostingView.REJECTED.equals(fenced.status()) ? Action.CANCELLED : action;
    }

    private Action applyPosting(String transferNo, PostingView posting, String reason) {
        TransferStatus target = switch (posting.status()) {
            case PostingView.POSTED -> TransferStatus.SUCCEEDED;
            case PostingView.REJECTED -> TransferStatus.FAILED;
            default -> TransferStatus.MANUAL_REVIEW;
        };
        stateMachine.transit(transferNo, target, posting.rejectCode(), posting.rejectReason(), reason);
        return Action.APPLIED_RESULT;
    }

    private TransferOrder requireOrder(String transferNo) {
        TransferOrder order = orderMapper.selectByTransferNo(transferNo);
        if (order == null) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        return order;
    }
}
