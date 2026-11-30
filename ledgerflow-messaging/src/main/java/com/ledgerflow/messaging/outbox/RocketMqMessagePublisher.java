package com.ledgerflow.messaging.outbox;

import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.messaging.config.MessagingProperties;
import com.ledgerflow.messaging.consume.MessageProperties;
import com.ledgerflow.messaging.domain.OutboxEvent;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "ledgerflow.messaging.rocketmq", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RocketMqMessagePublisher implements MessagePublisher, DisposableBean {
    private final DefaultMQProducer producer;
    private final int sendTimeoutMs;

    public RocketMqMessagePublisher(MessagingProperties properties) throws MQClientException {
        this.producer = new DefaultMQProducer(properties.rocketmq().producerGroup());
        this.producer.setNamesrvAddr(properties.rocketmq().nameServer());
        // The outbox relay owns retries; the client fails fast instead of retrying internally for long.
        this.producer.setRetryTimesWhenSendFailed(1);
        this.sendTimeoutMs = properties.rocketmq().sendTimeoutMs();
        this.producer.start();
        log.info("RocketMQ producer started group={} namesrv={}", properties.rocketmq().producerGroup(),
                properties.rocketmq().nameServer());
    }

    @Override
    public void publish(OutboxEvent event) throws Exception {
        Message message = new Message(event.getTopic(), event.getTag(), event.getMessageKey(),
                event.getPayload().getBytes(StandardCharsets.UTF_8));
        message.putUserProperty(MessageProperties.EVENT_ID, event.getEventId());
        message.putUserProperty(MessageProperties.EVENT_TYPE, event.getEventType());
        if (event.getTraceId() != null) {
            message.putUserProperty(TraceContext.MESSAGE_PROPERTY, event.getTraceId());
        }
        SendResult result = producer.send(message, sendTimeoutMs);
        if (result.getSendStatus() != SendStatus.SEND_OK) {
            // The broker did not confirm durable storage. Resending may duplicate (consumers tolerate that);
            // not resending could lose the event.
            throw new IllegalStateException("broker returned " + result.getSendStatus());
        }
    }

    @Override
    public void destroy() {
        producer.shutdown();
    }
}
