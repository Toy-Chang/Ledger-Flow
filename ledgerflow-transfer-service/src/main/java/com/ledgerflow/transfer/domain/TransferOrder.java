package com.ledgerflow.transfer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("transfer_orders")
public class TransferOrder {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String transferNo;
    private String requestId;
    private Long initiatorUserId;
    private Long fromAccountId;
    private Long toAccountId;
    private BigDecimal amount;
    private String remark;
    private TransferStatus status;
    private String failCode;
    private String failReason;
    private Integer dispatchCount;
    private LocalDate businessDate;
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;
}
