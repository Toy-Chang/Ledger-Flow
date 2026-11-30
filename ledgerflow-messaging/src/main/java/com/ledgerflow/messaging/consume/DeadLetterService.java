package com.ledgerflow.messaging.consume;

import com.ledgerflow.messaging.domain.DeadLetterMessage;
import com.ledgerflow.messaging.domain.DeadLetterStatus;
import com.ledgerflow.messaging.mapper.DeadLetterMessageMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class DeadLetterService {
    private static final int MAX_ERROR_LENGTH = 500;

    private final DeadLetterMessageMapper mapper;
    private final TransactionTemplate requiresNew;

    public DeadLetterService(DeadLetterMessageMapper mapper, PlatformTransactionManager transactionManager) {
        this.mapper = mapper;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void record(String consumerGroup, String eventId, MessageExt message, String traceId, Throwable error) {
        String lastError = truncate(rootMessage(error));
        requiresNew.executeWithoutResult(status -> {
            LocalDateTime now = LocalDateTime.now();
            DeadLetterMessage letter = new DeadLetterMessage();
            letter.setConsumerGroup(consumerGroup);
            letter.setTopic(message.getTopic());
            letter.setTag(message.getTags());
            letter.setMsgId(message.getMsgId());
            letter.setEventId(eventId);
            letter.setMessageKey(message.getKeys());
            letter.setPayload(new String(message.getBody(), StandardCharsets.UTF_8));
            letter.setTraceId(traceId);
            letter.setReconsumeTimes(message.getReconsumeTimes());
            letter.setLastError(lastError);
            letter.setStatus(DeadLetterStatus.NEW);
            letter.setCreatedAt(now);
            letter.setUpdatedAt(now);
            try {
                mapper.insert(letter);
            } catch (DuplicateKeyException duplicate) {
                mapper.reopen(consumerGroup, eventId, message.getReconsumeTimes(), lastError, now);
            }
        });
        log.error("Message dead-lettered group={} eventId={} key={} reconsumeTimes={} error={}", consumerGroup, eventId,
                message.getKeys(), message.getReconsumeTimes(), lastError);
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }
}
