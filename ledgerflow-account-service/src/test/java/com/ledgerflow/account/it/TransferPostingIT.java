package com.ledgerflow.account.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.account.entity.Account;
import com.ledgerflow.account.entity.User;
import com.ledgerflow.account.enums.AccountStatus;
import com.ledgerflow.account.enums.UserStatus;
import com.ledgerflow.account.mapper.AccountMapper;
import com.ledgerflow.account.mapper.UserMapper;
import com.ledgerflow.account.service.LedgerIntegrityService;
import com.ledgerflow.common.event.MessageTopics;
import com.ledgerflow.common.event.TransferCommandEvent;
import com.ledgerflow.messaging.consume.ConsumeOutcome;
import com.ledgerflow.messaging.consume.MessageProperties;
import com.ledgerflow.messaging.consume.ReliableMessageListener;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Ledger consistency against a real MySQL: idempotent consumption, rollback, dead letters, concurrency. */
class TransferPostingIT extends AbstractAccountIT {
    @Autowired
    ReliableMessageListener transferCommandListener;
    @Autowired
    AccountMapper accountMapper;
    @Autowired
    UserMapper userMapper;
    @Autowired
    LedgerIntegrityService integrityService;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper objectMapper;

    @Test
    void sameCommandDeliveredThreeTimesPostsOnce() throws Exception {
        long user = newUser();
        Account from = newAccount(user, "100.00");
        Account to = newAccount(newUser(), "0.00");
        MessageExt message = message(command("TF-DUP-1", user, from.getId(), to.getId(), "30.00"), 0);

        assertThat(transferCommandListener.consume(message)).isEqualTo(ConsumeOutcome.PROCESSED);
        assertThat(transferCommandListener.consume(message)).isEqualTo(ConsumeOutcome.DUPLICATE);
        assertThat(transferCommandListener.consume(message)).isEqualTo(ConsumeOutcome.DUPLICATE);

        assertThat(balance(from.getId())).isEqualByComparingTo("70.00");
        assertThat(balance(to.getId())).isEqualByComparingTo("30.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_transactions WHERE biz_no = 'TF-DUP-1'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void redispatchWithNewEventIdDoesNotPostTwice() throws Exception {
        long user = newUser();
        Account from = newAccount(user, "100.00");
        Account to = newAccount(newUser(), "0.00");
        transferCommandListener.consume(message(command("TF-RE-1", user, from.getId(), to.getId(), "10.00"), 0));
        transferCommandListener.consume(message(command("TF-RE-1", user, from.getId(), to.getId(), "10.00"), 0));

        assertThat(balance(from.getId())).isEqualByComparingTo("90.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transfer_postings WHERE transfer_no = 'TF-RE-1'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void insufficientBalanceIsRejectedWithoutMovingMoney() throws Exception {
        long user = newUser();
        Account from = newAccount(user, "5.00");
        Account to = newAccount(newUser(), "0.00");
        transferCommandListener.consume(message(command("TF-NSF-1", user, from.getId(), to.getId(), "6.00"), 0));

        assertThat(balance(from.getId())).isEqualByComparingTo("5.00");
        assertThat(jdbc.queryForObject("SELECT status FROM transfer_postings WHERE transfer_no = 'TF-NSF-1'", String.class))
                .isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE message_key = 'TF-NSF-1' AND tag = ?",
                Integer.class, MessageTopics.TAG_TRANSFER_REJECTED)).isEqualTo(1);
    }

    @Test
    void failingTransactionRollsBackEverythingAndDeadLettersAtLimit() throws Exception {
        long user = newUser();
        Account from = newAccount(user, "100.00");
        // An unparseable payload makes the handler throw inside the consume transaction (technical failure).
        MessageExt broken = new MessageExt();
        broken.setTopic(MessageTopics.TRANSFER_COMMAND);
        broken.setKeys("TF-BROKEN-1");
        broken.setBody("{not json".getBytes(StandardCharsets.UTF_8));
        broken.putUserProperty(MessageProperties.EVENT_ID, "evt-broken-1");

        broken.setReconsumeTimes(0);
        assertThat(transferCommandListener.consume(broken)).isEqualTo(ConsumeOutcome.RETRY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_consume_log WHERE event_id = 'evt-broken-1'", Integer.class))
                .as("consume log rolled back with the failed handler").isZero();

        broken.setReconsumeTimes(3);
        assertThat(transferCommandListener.consume(broken)).isEqualTo(ConsumeOutcome.DEAD_LETTERED);
        assertThat(jdbc.queryForObject("SELECT status FROM dead_letter_messages WHERE event_id = 'evt-broken-1'", String.class))
                .isEqualTo("NEW");
        assertThat(balance(from.getId())).isEqualByComparingTo("100.00");
    }

    /** A->B and B->A in parallel: no deadlock failures, money conserved, ledger invariants hold. */
    @Test
    void concurrentCrossTransfersConserveMoney() throws Exception {
        long userA = newUser();
        long userB = newUser();
        Account a = newAccount(userA, "1000.00");
        Account b = newAccount(userB, "1000.00");
        int perDirection = 40;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<java.util.concurrent.Future<ConsumeOutcome>> results = new ArrayList<>();
        for (int i = 0; i < perDirection; i++) {
            MessageExt ab = message(command("TF-AB-" + i, userA, a.getId(), b.getId(), "1.00"), 0);
            MessageExt ba = message(command("TF-BA-" + i, userB, b.getId(), a.getId(), "2.00"), 0);
            results.add(pool.submit(() -> { start.await(); return transferCommandListener.consume(ab); }));
            results.add(pool.submit(() -> { start.await(); return transferCommandListener.consume(ba); }));
        }
        start.countDown();
        for (var r : results) {
            assertThat(r.get(60, TimeUnit.SECONDS)).isEqualTo(ConsumeOutcome.PROCESSED);
        }
        pool.shutdown();

        assertThat(balance(a.getId())).isEqualByComparingTo("1040.00");
        assertThat(balance(b.getId())).isEqualByComparingTo("960.00");
        assertThat(integrityService.check().clean()).isTrue();
    }

    private MessageExt message(TransferCommandEvent command, int reconsumeTimes) throws Exception {
        MessageExt m = new MessageExt();
        m.setTopic(MessageTopics.TRANSFER_COMMAND);
        m.setKeys(command.transferNo());
        m.setBody(objectMapper.writeValueAsBytes(command));
        m.putUserProperty(MessageProperties.EVENT_ID, command.eventId());
        m.setReconsumeTimes(reconsumeTimes);
        return m;
    }

    private static TransferCommandEvent command(String no, long initiator, Long from, Long to, String amount) {
        return new TransferCommandEvent(UUID.randomUUID().toString(), no, initiator, from, to, new BigDecimal(amount),
                null, LocalDate.now(), Instant.now());
    }

    private BigDecimal balance(Long accountId) {
        return accountMapper.selectById(accountId).getBalance();
    }

    private long newUser() {
        User u = new User();
        String name = "u" + UUID.randomUUID().toString().substring(0, 12);
        u.setUsername(name);
        u.setEmail(name + "@example.com");
        u.setPasswordHash("x");
        u.setStatus(UserStatus.ACTIVE);
        u.setCreatedAt(LocalDateTime.now());
        u.setUpdatedAt(LocalDateTime.now());
        userMapper.insert(u);
        return u.getId();
    }

    /** Opening balance is booked as a DEPOSIT entry so the ledger invariants hold from the start. */
    private Account newAccount(long userId, String opening) {
        Account acc = new Account();
        acc.setAccountNo("LFIT" + UUID.randomUUID().toString().substring(0, 12));
        acc.setUserId(userId);
        acc.setAccountName("it");
        acc.setBalance(new BigDecimal(opening));
        acc.setStatus(AccountStatus.ACTIVE);
        acc.setVersion(0);
        acc.setCreatedAt(LocalDateTime.now());
        acc.setUpdatedAt(LocalDateTime.now());
        accountMapper.insert(acc);
        if (new BigDecimal(opening).signum() > 0) {
            jdbc.update("INSERT INTO account_transactions (transaction_no, account_id, transaction_type, amount, "
                            + "balance_before, balance_after, request_id) VALUES (?, ?, 'DEPOSIT', ?, 0, ?, ?)",
                    "TXIT" + UUID.randomUUID().toString().substring(0, 20), acc.getId(), opening, opening, "open-" + acc.getId());
        }
        return acc;
    }
}
