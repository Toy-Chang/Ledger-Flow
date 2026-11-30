package com.ledgerflow.messaging.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.security.CurrentUser;
import com.ledgerflow.messaging.domain.DeadLetterMessage;
import com.ledgerflow.messaging.domain.DeadLetterStatus;
import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.domain.OutboxStatus;
import com.ledgerflow.messaging.mapper.DeadLetterMessageMapper;
import com.ledgerflow.messaging.mapper.OutboxEventMapper;
import com.ledgerflow.messaging.outbox.MessagePublisher;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator entry points for messages that could not be delivered or processed automatically.
 * Mounted under {@code /api/v1/admin/**}, which every service restricts to ROLE_ADMIN.
 */
@Slf4j
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/messaging")
public class MessagingAdminController {
    private final OutboxEventMapper outboxEventMapper;
    private final DeadLetterMessageMapper deadLetterMapper;
    private final MessagePublisher publisher;

    @Operation(summary = "List outbox events by status")
    @GetMapping("/outbox")
    public ApiResponse<IPage<OutboxEvent>> outbox(@RequestParam(defaultValue = "FAILED") OutboxStatus status,
                                                  @RequestParam(defaultValue = "1") @Min(1) long page,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return ApiResponse.success(outboxEventMapper.selectPage(Page.of(page, size),
                new LambdaQueryWrapper<OutboxEvent>().eq(OutboxEvent::getStatus, status).orderByAsc(OutboxEvent::getId)));
    }

    @Operation(summary = "Reset a FAILED outbox event so the relay sends it again")
    @PostMapping("/outbox/{id}/retry")
    public ApiResponse<Void> retryOutbox(@PathVariable Long id, @AuthenticationPrincipal CurrentUser user) {
        if (outboxEventMapper.resetFailed(id, LocalDateTime.now()) != 1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "outbox event not found or not FAILED");
        }
        log.info("Outbox event reset id={} by={}", id, user.username());
        return ApiResponse.success(null);
    }

    @Operation(summary = "List business dead letters")
    @GetMapping("/dead-letters")
    public ApiResponse<IPage<DeadLetterMessage>> deadLetters(@RequestParam(defaultValue = "NEW") DeadLetterStatus status,
                                                             @RequestParam(defaultValue = "1") @Min(1) long page,
                                                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return ApiResponse.success(deadLetterMapper.selectPage(Page.of(page, size),
                new LambdaQueryWrapper<DeadLetterMessage>().eq(DeadLetterMessage::getStatus, status)
                        .orderByAsc(DeadLetterMessage::getId)));
    }

    /**
     * Re-sends the stored message with its original eventId. The failed attempts were rolled back, so the consume
     * log has no entry for that eventId and the consumer processes it normally.
     */
    @Operation(summary = "Re-send a dead letter to its original topic")
    @PostMapping("/dead-letters/{id}/redrive")
    public ApiResponse<Void> redrive(@PathVariable Long id, @AuthenticationPrincipal CurrentUser user) {
        DeadLetterMessage letter = deadLetterMapper.selectById(id);
        if (letter == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (letter.getStatus() != DeadLetterStatus.NEW) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "dead letter already handled");
        }
        OutboxEvent event = new OutboxEvent();
        event.setEventId(letter.getEventId());
        event.setTopic(letter.getTopic());
        event.setTag(letter.getTag());
        event.setMessageKey(letter.getMessageKey());
        event.setPayload(letter.getPayload());
        event.setTraceId(letter.getTraceId());
        event.setEventType("REDRIVE");
        try {
            publisher.publish(event);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE, "redrive publish failed: " + ex.getMessage());
        }
        deadLetterMapper.close(id, DeadLetterStatus.REDRIVEN.name(), user.username(), "redriven", LocalDateTime.now());
        log.info("Dead letter redriven id={} eventId={} by={}", id, letter.getEventId(), user.username());
        return ApiResponse.success(null);
    }

    @Operation(summary = "Close a dead letter without re-sending (requires a note)")
    @PostMapping("/dead-letters/{id}/ignore")
    public ApiResponse<Void> ignore(@PathVariable Long id, @Valid @RequestBody NoteRequest request,
                                    @AuthenticationPrincipal CurrentUser user) {
        if (deadLetterMapper.close(id, DeadLetterStatus.IGNORED.name(), user.username(), request.note(),
                LocalDateTime.now()) != 1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "dead letter not found or already handled");
        }
        return ApiResponse.success(null);
    }

    public record NoteRequest(@NotBlank @Size(max = 255) String note) {
    }
}
