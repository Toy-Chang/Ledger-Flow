package com.ledgerflow.transfer.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.event.MessageTopics;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.security.CurrentUser;
import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.common.util.Money;
import com.ledgerflow.messaging.outbox.OutboxService;
import com.ledgerflow.transfer.config.TransferProperties;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.domain.TransferStatusHistory;
import com.ledgerflow.transfer.dto.CreateTransferRequest;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.mapper.TransferStatusHistoryMapper;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class TransferService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TransferOrderMapper orderMapper;
    private final TransferStatusHistoryMapper historyMapper;
    private final OutboxService outboxService;
    private final StringRedisTemplate redisTemplate;
    private final TransactionTemplate transactionTemplate;
    private final TransferProperties properties;
    private final ZoneId businessZone;

    public TransferService(TransferOrderMapper orderMapper, TransferStatusHistoryMapper historyMapper,
                           OutboxService outboxService, StringRedisTemplate redisTemplate,
                           TransactionTemplate transactionTemplate, TransferProperties properties) {
        this.orderMapper = orderMapper;
        this.historyMapper = historyMapper;
        this.outboxService = outboxService;
        this.redisTemplate = redisTemplate;
        this.transactionTemplate = transactionTemplate;
        this.properties = properties;
        this.businessZone = ZoneId.of(properties.businessZone());
    }

    public record CreateResult(TransferOrder order, boolean created) {
    }

    /**
     * Accepts a transfer: one local transaction writes the order (PENDING), its first history row and the
     * TransferRequested outbox event. Ledger posting happens asynchronously in the account service.
     * Idempotency: Redis SETNX as the fast path, UNIQUE(initiator_user_id, request_id) as the guarantee.
     */
    public CreateResult create(CreateTransferRequest request, CurrentUser user) {
        BigDecimal amount = Money.normalizePositive(request.amount());
        if (Objects.equals(request.fromAccountId(), request.toAccountId())) {
            throw new BusinessException(ErrorCode.SAME_ACCOUNT_TRANSFER);
        }
        String key = "idempotency:transfer:" + user.id() + ":" + request.requestId();
        if (!tryAcquire(key)) {
            TransferOrder existing = orderMapper.selectByRequest(user.id(), request.requestId());
            if (existing == null) {
                // Another request with this requestId is being processed right now.
                throw new BusinessException(ErrorCode.DUPLICATE_REQUEST);
            }
            return replay(existing, request, amount);
        }
        try {
            return transactionTemplate.execute(status -> {
                TransferOrder existing = orderMapper.selectByRequest(user.id(), request.requestId());
                if (existing != null) {
                    return replay(existing, request, amount);
                }
                return new CreateResult(insertOrder(request, amount, user), true);
            });
        } catch (DuplicateKeyException raced) {
            TransferOrder existing = orderMapper.selectByRequest(user.id(), request.requestId());
            if (existing == null) {
                // transfer_no collision (practically impossible); let the client retry with the same requestId.
                release(key);
                throw new BusinessException(ErrorCode.STATE_CONFLICT, "please retry");
            }
            return replay(existing, request, amount);
        } catch (RuntimeException ex) {
            release(key);
            throw ex;
        }
    }

    private TransferOrder insertOrder(CreateTransferRequest request, BigDecimal amount, CurrentUser user) {
        LocalDateTime now = LocalDateTime.now();
        TransferOrder order = new TransferOrder();
        order.setTransferNo(nextTransferNo());
        order.setRequestId(request.requestId());
        order.setInitiatorUserId(user.id());
        order.setFromAccountId(request.fromAccountId());
        order.setToAccountId(request.toAccountId());
        order.setAmount(amount);
        order.setRemark(request.remark());
        order.setStatus(TransferStatus.PENDING);
        order.setDispatchCount(1);
        order.setBusinessDate(LocalDate.now(businessZone));
        order.setVersion(0);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        orderMapper.insert(order);

        TransferStatusHistory history = new TransferStatusHistory();
        history.setTransferNo(order.getTransferNo());
        history.setToStatus(TransferStatus.PENDING.name());
        history.setReason("created");
        history.setTraceId(TraceContext.get());
        history.setCreatedAt(now);
        historyMapper.insert(history);

        enqueueCommand(order);
        log.info("Transfer accepted transferNo={} from={} to={} amount={}", order.getTransferNo(),
                order.getFromAccountId(), order.getToAccountId(), amount);
        return order;
    }

    /** Writes a TransferRequested command; each (re-)dispatch gets a new eventId but keeps the transferNo. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCommand(TransferOrder order) {
        TransferCommandEvent command = toCommand(order, UUID.randomUUID().toString());
        outboxService.enqueue(command.eventId(), MessageTopics.TRANSFER_COMMAND, MessageTopics.TAG_TRANSFER_REQUESTED,
                order.getTransferNo(), order.getTransferNo(), MessageTopics.TAG_TRANSFER_REQUESTED, command);
    }

    public TransferCommandEvent toCommand(TransferOrder order, String eventId) {
        return new TransferCommandEvent(eventId, order.getTransferNo(), order.getInitiatorUserId(),
                order.getFromAccountId(), order.getToAccountId(), order.getAmount(), order.getRemark(),
                order.getBusinessDate(), Instant.now());
    }

    public TransferOrder get(String transferNo, CurrentUser user) {
        TransferOrder order = orderMapper.selectByTransferNo(transferNo);
        // Hide other users' transfers the same way CoreLedger hides other users' accounts.
        if (order == null || (!user.isAdmin() && !Objects.equals(order.getInitiatorUserId(), user.id()))) {
            throw new BusinessException(ErrorCode.TRANSFER_NOT_FOUND);
        }
        return order;
    }

    public IPage<TransferOrder> list(TransferStatus status, long page, long size, CurrentUser user) {
        LambdaQueryWrapper<TransferOrder> wrapper = new LambdaQueryWrapper<TransferOrder>()
                .eq(status != null, TransferOrder::getStatus, status)
                .eq(!user.isAdmin(), TransferOrder::getInitiatorUserId, user.id())
                .orderByDesc(TransferOrder::getId);
        return orderMapper.selectPage(Page.of(page, size), wrapper);
    }

    private CreateResult replay(TransferOrder existing, CreateTransferRequest request, BigDecimal amount) {
        boolean same = Objects.equals(existing.getFromAccountId(), request.fromAccountId())
                && Objects.equals(existing.getToAccountId(), request.toAccountId())
                && existing.getAmount().compareTo(amount) == 0;
        if (!same) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        return new CreateResult(existing, false);
    }

    /** Redis failure degrades to the database unique key instead of rejecting the request. */
    private boolean tryAcquire(String key) {
        try {
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(key, "1", Duration.ofSeconds(properties.idempotencyTtlSeconds()));
            return !Boolean.FALSE.equals(acquired);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable for idempotency, falling back to DB unique key: {}", ex.getMessage());
            return true;
        }
    }

    private void release(String key) {
        try {
            redisTemplate.delete(key);
        } catch (DataAccessException ex) {
            log.warn("Failed to release idempotency key {}", key);
        }
    }

    static String nextTransferNo() {
        return "TF" + System.currentTimeMillis() + String.format("%08d", RANDOM.nextInt(100_000_000));
    }
}
