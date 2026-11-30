package com.ledgerflow.account.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.account.entity.Account;
import com.ledgerflow.account.entity.AccountTransaction;
import com.ledgerflow.account.entity.TransferPosting;
import com.ledgerflow.account.enums.AccountStatus;
import com.ledgerflow.account.enums.PostingStatus;
import com.ledgerflow.account.mapper.AccountMapper;
import com.ledgerflow.account.mapper.AccountTransactionMapper;
import com.ledgerflow.account.mapper.AuditLogMapper;
import com.ledgerflow.account.mapper.TransferPostingMapper;
import com.ledgerflow.common.event.MessageTopics;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.messaging.outbox.OutboxService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class TransferPostingServiceTest {
    @Mock
    private AccountMapper accountMapper;
    @Mock
    private AccountTransactionMapper transactionMapper;
    @Mock
    private TransferPostingMapper postingMapper;
    @Mock
    private AuditLogMapper auditLogMapper;
    @Mock
    private OutboxService outboxService;
    @Mock
    private StringRedisTemplate redisTemplate;

    private TransferPostingService service;

    @BeforeEach
    void setUp() {
        service = new TransferPostingService(accountMapper, transactionMapper, postingMapper, auditLogMapper,
                outboxService, redisTemplate, new SimpleMeterRegistry());
    }

    @Test
    void postsBothLegsAndEmitsPostedEvent() {
        when(accountMapper.selectForUpdate(1L)).thenReturn(account(1L, 10L, "100.00"));
        when(accountMapper.selectForUpdate(2L)).thenReturn(account(2L, 20L, "5.00"));
        when(accountMapper.updateById(any(Account.class))).thenReturn(1);

        TransferPosting posting = service.post(command("TF1", 2L, 1L, 20L, "5.00"));

        assertEquals(PostingStatus.POSTED, posting.getStatus());
        ArgumentCaptor<AccountTransaction> entries = ArgumentCaptor.forClass(AccountTransaction.class);
        verify(transactionMapper, times(2)).insert(entries.capture());
        assertEquals("TRANSFER_OUT", entries.getAllValues().get(0).getTransactionType().name());
        assertEquals(new BigDecimal("0.00"), entries.getAllValues().get(0).getBalanceAfter());
        assertEquals(new BigDecimal("105.00"), entries.getAllValues().get(1).getBalanceAfter());
        verify(outboxService).enqueue(anyString(), eq(MessageTopics.TRANSFER_RESULT), eq(MessageTopics.TAG_TRANSFER_POSTED),
                eq("TF1"), eq("TF1"), anyString(), any());
    }

    @Test
    void locksAccountsInAscendingIdOrder() {
        when(accountMapper.selectForUpdate(1L)).thenReturn(account(1L, 10L, "100.00"));
        when(accountMapper.selectForUpdate(2L)).thenReturn(account(2L, 20L, "100.00"));
        when(accountMapper.updateById(any(Account.class))).thenReturn(1);

        service.post(command("TF1", 2L, 1L, 20L, "1.00"));

        var order = inOrder(accountMapper);
        order.verify(accountMapper).selectForUpdate(1L);
        order.verify(accountMapper).selectForUpdate(2L);
    }

    @Test
    void insufficientBalanceIsRecordedAsRejection() {
        when(accountMapper.selectForUpdate(1L)).thenReturn(account(1L, 10L, "1.00"));
        when(accountMapper.selectForUpdate(2L)).thenReturn(account(2L, 20L, "0.00"));

        TransferPosting posting = service.post(command("TF2", 1L, 2L, 10L, "5.00"));

        assertEquals(PostingStatus.REJECTED, posting.getStatus());
        assertEquals("INSUFFICIENT_BALANCE", posting.getRejectCode());
        verify(accountMapper, never()).updateById(any(Account.class));
        verify(transactionMapper, never()).insert(any(AccountTransaction.class));
        verify(outboxService).enqueue(anyString(), eq(MessageTopics.TRANSFER_RESULT), eq(MessageTopics.TAG_TRANSFER_REJECTED),
                eq("TF2"), eq("TF2"), anyString(), any());
    }

    @Test
    void sourceAccountOfAnotherUserIsRejected() {
        when(accountMapper.selectForUpdate(1L)).thenReturn(account(1L, 99L, "100.00"));
        when(accountMapper.selectForUpdate(2L)).thenReturn(account(2L, 20L, "0.00"));

        TransferPosting posting = service.post(command("TF3", 1L, 2L, 10L, "5.00"));

        assertEquals("ACCOUNT_NOT_OWNED", posting.getRejectCode());
    }

    @Test
    void repeatedCommandReturnsExistingPostingWithoutSideEffects() {
        TransferPosting existing = new TransferPosting();
        existing.setStatus(PostingStatus.POSTED);
        when(postingMapper.selectByTransferNo("TF4")).thenReturn(existing);

        assertSame(existing, service.post(command("TF4", 1L, 2L, 10L, "5.00")));
        verify(accountMapper, never()).selectForUpdate(any());
        verify(outboxService, never()).enqueue(any(), any(), any(), any(), any(), any(), any());
    }

    private static TransferCommandEvent command(String no, Long from, Long to, Long initiator, String amount) {
        return new TransferCommandEvent("evt-" + no, no, initiator, from, to, new BigDecimal(amount), null,
                LocalDate.now(), Instant.now());
    }

    private static Account account(Long id, Long userId, String balance) {
        Account a = new Account();
        a.setId(id);
        a.setUserId(userId);
        a.setBalance(new BigDecimal(balance));
        a.setStatus(AccountStatus.ACTIVE);
        a.setVersion(0);
        return a;
    }
}
