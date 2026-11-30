package com.ledgerflow.account.service;

import com.ledgerflow.account.common.util.TransactionNoGenerator;
import com.ledgerflow.account.entity.Account;
import com.ledgerflow.account.entity.AccountTransaction;
import com.ledgerflow.account.entity.AuditLog;
import com.ledgerflow.account.entity.TransferPosting;
import com.ledgerflow.account.enums.AccountStatus;
import com.ledgerflow.account.enums.PostingStatus;
import com.ledgerflow.account.enums.TransactionType;
import com.ledgerflow.account.mapper.AccountMapper;
import com.ledgerflow.account.mapper.AccountTransactionMapper;
import com.ledgerflow.account.mapper.AuditLogMapper;
import com.ledgerflow.account.mapper.TransferPostingMapper;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.event.MessageTopics;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.common.event.TransferResultEvent;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.ReversalRequest;
import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.common.util.Money;
import com.ledgerflow.messaging.outbox.OutboxService;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Executes transfer postings. Both accounts live in this service's database, so debit, credit, the two ledger
 * entries, the posting record and the result event are written in ONE local transaction (decision D1).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TransferPostingService {
    private final AccountMapper accountMapper;
    private final AccountTransactionMapper transactionMapper;
    private final TransferPostingMapper postingMapper;
    private final AuditLogMapper auditLogMapper;
    private final OutboxService outboxService;
    private final StringRedisTemplate redisTemplate;
    private final MeterRegistry meterRegistry;

    /**
     * Posts a transfer or records a business rejection. Idempotent on {@code transferNo}: a second command for the
     * same transfer (duplicate delivery or a recovery re-dispatch) returns the existing posting and emits nothing.
     * Runs inside the consumer transaction that also wrote the consume log.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public TransferPosting post(TransferCommandEvent command) {
        TransferPosting existing = postingMapper.selectByTransferNo(command.transferNo());
        if (existing != null) {
            log.info("Transfer already posted transferNo={} status={}", command.transferNo(), existing.getStatus());
            return existing;
        }
        if (!Money.isValidPositive(command.amount())) {
            return reject(command, ErrorCode.INVALID_PARAMETER, "invalid amount");
        }
        if (Objects.equals(command.fromAccountId(), command.toAccountId())) {
            return reject(command, ErrorCode.SAME_ACCOUNT_TRANSFER, ErrorCode.SAME_ACCOUNT_TRANSFER.getMessage());
        }
        BigDecimal amount = Money.normalizePositive(command.amount());

        // Lock both rows in ascending id order: A->B and B->A running concurrently cannot deadlock.
        long first = Math.min(command.fromAccountId(), command.toAccountId());
        long second = Math.max(command.fromAccountId(), command.toAccountId());
        Account a1 = accountMapper.selectForUpdate(first);
        Account a2 = accountMapper.selectForUpdate(second);
        Account from = command.fromAccountId() == first ? a1 : a2;
        Account to = command.fromAccountId() == first ? a2 : a1;

        // Re-check after acquiring the locks: a concurrent command for the same transfer may have committed while
        // this one waited. The unique key on transfer_no stays as the final guard.
        existing = postingMapper.selectByTransferNo(command.transferNo());
        if (existing != null) {
            return existing;
        }
        if (from == null || to == null) {
            return reject(command, ErrorCode.ACCOUNT_NOT_FOUND, ErrorCode.ACCOUNT_NOT_FOUND.getMessage());
        }
        if (!Objects.equals(from.getUserId(), command.initiatorUserId())) {
            return reject(command, ErrorCode.ACCOUNT_NOT_OWNED, ErrorCode.ACCOUNT_NOT_OWNED.getMessage());
        }
        if (from.getStatus() != AccountStatus.ACTIVE || to.getStatus() != AccountStatus.ACTIVE) {
            return reject(command, ErrorCode.ACCOUNT_DISABLED, ErrorCode.ACCOUNT_DISABLED.getMessage());
        }
        if (from.getBalance().compareTo(amount) < 0) {
            return reject(command, ErrorCode.INSUFFICIENT_BALANCE, ErrorCode.INSUFFICIENT_BALANCE.getMessage());
        }

        String requestId = "TRF:" + command.transferNo();
        move(from, to, amount, TransactionType.TRANSFER_OUT, TransactionType.TRANSFER_IN, requestId,
                command.transferNo(), command.remark());

        LocalDateTime now = LocalDateTime.now();
        TransferPosting posting = newPosting(command, amount, now);
        posting.setStatus(PostingStatus.POSTED);
        posting.setPostedAt(now);
        postingMapper.insert(posting);
        emitResult(command.transferNo(), TransferResultEvent.POSTED, null, null);
        meterRegistry.counter("ledgerflow.postings", "result", "POSTED").increment();
        log.info("Transfer posted transferNo={} from={} to={} amount={}", command.transferNo(), from.getId(),
                to.getId(), amount);
        return posting;
    }

    /**
     * Reverses a POSTED transfer: debits the original target and credits the original source. Only one reversal
     * per transfer is possible (status check under row lock + unique (account_id, request_id) on entries).
     * Repeating the call with the same requestId returns the existing result.
     */
    @Transactional
    public TransferPosting reverse(String transferNo, ReversalRequest request) {
        TransferPosting posting = postingMapper.selectByTransferNoForUpdate(transferNo);
        if (posting == null) {
            throw new BusinessException(ErrorCode.POSTING_NOT_FOUND);
        }
        if (posting.getStatus() == PostingStatus.REVERSED) {
            if (request.requestId().equals(posting.getReversalRequestId())) {
                return posting;
            }
            throw new BusinessException(ErrorCode.REVERSAL_NOT_ALLOWED, "posting already reversed");
        }
        if (posting.getStatus() != PostingStatus.POSTED) {
            throw new BusinessException(ErrorCode.REVERSAL_NOT_ALLOWED);
        }
        long first = Math.min(posting.getFromAccountId(), posting.getToAccountId());
        long second = Math.max(posting.getFromAccountId(), posting.getToAccountId());
        Account a1 = accountMapper.selectForUpdate(first);
        Account a2 = accountMapper.selectForUpdate(second);
        Account originalFrom = posting.getFromAccountId() == first ? a1 : a2;
        Account originalTo = posting.getFromAccountId() == first ? a2 : a1;
        if (originalTo.getBalance().compareTo(posting.getAmount()) < 0) {
            // Never drive a balance negative to repair a discrepancy; this needs a human decision.
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE, "target account balance is insufficient for reversal");
        }
        move(originalTo, originalFrom, posting.getAmount(), TransactionType.REVERSAL_OUT, TransactionType.REVERSAL_IN,
                "REV:" + transferNo, transferNo, truncate("reversal: " + request.reason()));
        LocalDateTime now = LocalDateTime.now();
        posting.setStatus(PostingStatus.REVERSED);
        posting.setReversedAt(now);
        posting.setReversalRequestId(request.requestId());
        posting.setUpdatedAt(now);
        postingMapper.updateById(posting);

        AuditLog audit = new AuditLog();
        audit.setUsername(request.operator());
        audit.setOperation("TRANSFER_REVERSAL");
        audit.setResource("TRANSFER:" + transferNo);
        audit.setRequestId(TraceContext.get());
        audit.setResult("SUCCESS");
        audit.setCreatedAt(now);
        auditLogMapper.insert(audit);
        log.warn("Transfer reversed transferNo={} operator={} requestId={}", transferNo, request.operator(), request.requestId());
        return posting;
    }

    /**
     * Operator cancellation of a transfer that never reached the ledger. Writes a REJECTED posting as a fence:
     * any command for this transfer that arrives later finds the posting and does nothing, so the money can no
     * longer move. If the transfer was already posted or rejected, returns that result unchanged.
     */
    @Transactional
    public TransferPosting cancel(TransferCommandEvent command) {
        TransferPosting existing = postingMapper.selectByTransferNo(command.transferNo());
        if (existing != null) {
            return existing;
        }
        return reject(command, "CANCELLED", "cancelled by operator after recovery was exhausted");
    }

    private void move(Account debit, Account credit, BigDecimal amount, TransactionType debitType,
                      TransactionType creditType, String requestId, String bizNo, String remark) {
        BigDecimal debitBefore = debit.getBalance();
        BigDecimal creditBefore = credit.getBalance();
        LocalDateTime now = LocalDateTime.now();
        updateBalance(debit, debitBefore.subtract(amount), now);
        updateBalance(credit, creditBefore.add(amount), now);
        insertEntry(debit.getId(), debitType, amount, debitBefore, debit.getBalance(), requestId, bizNo, remark, now);
        insertEntry(credit.getId(), creditType, amount, creditBefore, credit.getBalance(), requestId, bizNo, remark, now);
        evictCacheAfterCommit(debit.getId(), credit.getId());
    }

    private void updateBalance(Account account, BigDecimal newBalance, LocalDateTime now) {
        account.setBalance(newBalance);
        account.setUpdatedAt(now);
        // The row is locked, so the @Version check cannot fail unless something bypassed the lock; a failure is
        // a technical error and rolls back the whole posting (the message is then retried).
        if (accountMapper.updateById(account) != 1) {
            throw new IllegalStateException("account update affected no row accountId=" + account.getId());
        }
    }

    private void insertEntry(Long accountId, TransactionType type, BigDecimal amount, BigDecimal before,
                             BigDecimal after, String requestId, String bizNo, String remark, LocalDateTime now) {
        AccountTransaction entry = new AccountTransaction();
        entry.setTransactionNo(TransactionNoGenerator.next());
        entry.setAccountId(accountId);
        entry.setTransactionType(type);
        entry.setAmount(amount);
        entry.setBalanceBefore(before);
        entry.setBalanceAfter(after);
        entry.setRequestId(requestId);
        entry.setBizNo(bizNo);
        entry.setRemark(remark);
        entry.setCreatedAt(now);
        transactionMapper.insert(entry);
    }

    private TransferPosting reject(TransferCommandEvent command, ErrorCode code, String reason) {
        return reject(command, code.name(), reason);
    }

    private TransferPosting reject(TransferCommandEvent command, String code, String reason) {
        LocalDateTime now = LocalDateTime.now();
        TransferPosting posting = newPosting(command, command.amount() == null ? BigDecimal.ZERO : command.amount(), now);
        posting.setStatus(PostingStatus.REJECTED);
        posting.setRejectCode(code);
        posting.setRejectReason(reason);
        postingMapper.insert(posting);
        emitResult(command.transferNo(), TransferResultEvent.REJECTED, code, reason);
        meterRegistry.counter("ledgerflow.postings", "result", "REJECTED").increment();
        log.info("Transfer rejected transferNo={} code={}", command.transferNo(), code);
        return posting;
    }

    private TransferPosting newPosting(TransferCommandEvent command, BigDecimal amount, LocalDateTime now) {
        TransferPosting posting = new TransferPosting();
        posting.setTransferNo(command.transferNo());
        posting.setFromAccountId(command.fromAccountId());
        posting.setToAccountId(command.toAccountId());
        posting.setAmount(amount);
        posting.setInitiatorUserId(command.initiatorUserId());
        posting.setBusinessDate(command.businessDate());
        posting.setCreatedAt(now);
        posting.setUpdatedAt(now);
        return posting;
    }

    private void emitResult(String transferNo, String result, String rejectCode, String rejectReason) {
        String eventId = UUID.randomUUID().toString();
        TransferResultEvent event = new TransferResultEvent(eventId, transferNo, result, rejectCode, rejectReason, Instant.now());
        String tag = TransferResultEvent.POSTED.equals(result)
                ? MessageTopics.TAG_TRANSFER_POSTED : MessageTopics.TAG_TRANSFER_REJECTED;
        outboxService.enqueue(eventId, MessageTopics.TRANSFER_RESULT, tag, transferNo, transferNo, tag, event);
    }

    private void evictCacheAfterCommit(Long... accountIds) {
        Runnable evict = () -> {
            for (Long id : accountIds) {
                redisTemplate.delete("cache:account:" + id);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            evict.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    evict.run();
                } catch (RuntimeException ex) {
                    // The cache TTL bounds staleness; never fail a committed posting because Redis is down.
                    log.warn("Account cache eviction failed: {}", ex.getMessage());
                }
            }
        });
    }

    private static String truncate(String text) {
        return text.length() <= 255 ? text : text.substring(0, 255);
    }
}
