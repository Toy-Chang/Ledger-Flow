package com.ledgerflow.messaging.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("dead_letter_messages")
public class DeadLetterMessage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String consumerGroup;
    private String topic;
    private String tag;
    private String msgId;
    private String eventId;
    private String messageKey;
    private String payload;
    private String traceId;
    private Integer reconsumeTimes;
    private String lastError;
    private DeadLetterStatus status;
    private String handledBy;
    private String note;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime handledAt;
}
