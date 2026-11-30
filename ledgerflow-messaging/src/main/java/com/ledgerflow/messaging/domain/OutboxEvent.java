package com.ledgerflow.messaging.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("outbox_events")
public class OutboxEvent {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String eventId;
    private String aggregateId;
    private String eventType;
    private String topic;
    private String tag;
    private String messageKey;
    private String payload;
    private String traceId;
    private OutboxStatus status;
    private Integer attempts;
    private LocalDateTime nextAttemptAt;
    private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime sentAt;
}
