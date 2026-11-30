package com.ledgerflow.transfer.dto;

import com.ledgerflow.transfer.domain.TransferOrder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record TransferResponse(
        String transferNo,
        String requestId,
        Long initiatorUserId,
        Long fromAccountId,
        Long toAccountId,
        BigDecimal amount,
        String remark,
        String status,
        String failCode,
        String failReason,
        Integer dispatchCount,
        LocalDate businessDate,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime completedAt
) {
    public static TransferResponse of(TransferOrder o) {
        return new TransferResponse(o.getTransferNo(), o.getRequestId(), o.getInitiatorUserId(), o.getFromAccountId(),
                o.getToAccountId(), o.getAmount(), o.getRemark(), o.getStatus().name(), o.getFailCode(), o.getFailReason(),
                o.getDispatchCount(), o.getBusinessDate(), o.getCreatedAt(), o.getUpdatedAt(), o.getCompletedAt());
    }
}
