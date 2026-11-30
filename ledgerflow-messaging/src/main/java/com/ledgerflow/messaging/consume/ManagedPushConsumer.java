package com.ledgerflow.messaging.consume;

import com.ledgerflow.messaging.config.MessagingProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.springframework.context.SmartLifecycle;

/** Push consumer bound to the Spring lifecycle. */
@Slf4j
public class ManagedPushConsumer implements SmartLifecycle {
    private final DefaultMQPushConsumer consumer;
    private final String topic;
    private volatile boolean running;

    public ManagedPushConsumer(String consumerGroup, String topic, String tagExpression,
                               MessageListenerConcurrently listener, MessagingProperties properties) {
        this.topic = topic;
        this.consumer = new DefaultMQPushConsumer(consumerGroup);
        consumer.setNamesrvAddr(properties.rocketmq().nameServer());
        consumer.setConsumeThreadMin(properties.consumer().threadsMin());
        consumer.setConsumeThreadMax(properties.consumer().threadsMax());
        consumer.setConsumeMessageBatchMaxSize(1);
        // Broker retries stay above the business limit so the business dead-letter table is reached first. The
        // broker %DLQ% topic only receives a message if writing the dead letter itself keeps failing.
        consumer.setMaxReconsumeTimes(properties.consumer().maxRetries() + 3);
        consumer.registerMessageListener(listener);
        try {
            consumer.subscribe(topic, tagExpression);
        } catch (MQClientException ex) {
            throw new IllegalStateException("subscribe failed topic=" + topic, ex);
        }
    }

    @Override
    public void start() {
        try {
            consumer.start();
            running = true;
            log.info("RocketMQ consumer started group={} topic={}", consumer.getConsumerGroup(), topic);
        } catch (MQClientException ex) {
            throw new IllegalStateException("consumer start failed group=" + consumer.getConsumerGroup(), ex);
        }
    }

    @Override
    public void stop() {
        consumer.shutdown();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
