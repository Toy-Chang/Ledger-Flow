package com.ledgerflow.account.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ledgerflow.account.enums.PostingStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Ledger-side outcome of one transfer order. One row per transfer number (unique key). */
@Getter
@Setter
@TableName("transfer_postings")
public class TransferPosting {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String transferNo;
    private Long fromAccountId;
    private Long toAccountId;
    private BigDecimal amount;
    private Long initiatorUserId;
    private LocalDate businessDate;
    private PostingStatus status;
    private String rejectCode;
    private String rejectReason;
    private LocalDateTime postedAt;
    private LocalDateTime reversedAt;
    private String reversalRequestId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
