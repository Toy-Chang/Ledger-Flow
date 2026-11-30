package com.ledgerflow.account.it;

import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.outbox.MessagePublisher;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Real MySQL 8 and Redis 7 via Testcontainers. RocketMQ is disabled; outbox events are captured by
 * {@link RecordingPublisher} and message consumption is driven by calling the listener directly.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "ledgerflow.messaging.rocketmq.enabled=false",
        "ledgerflow.messaging.outbox.relay-enabled=false",
        "ledgerflow.security.jwt.secret=integration_test_secret_that_is_long_enough_32",
        "ledgerflow.security.internal-token=integration-internal-token"
})
@Import(AbstractAccountIT.TestMessaging.class)
public abstract class AbstractAccountIT {
    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ledgerflow_account");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @TestConfiguration
    static class TestMessaging {
        @Bean
        @Primary
        RecordingPublisher recordingPublisher() {
            return new RecordingPublisher();
        }
    }

    public static class RecordingPublisher implements MessagePublisher {
        public final List<OutboxEvent> published = new CopyOnWriteArrayList<>();
        public volatile boolean fail;

        @Override
        public void publish(OutboxEvent event) {
            if (fail) {
                throw new IllegalStateException("simulated broker failure");
            }
            published.add(event);
        }
    }
}
