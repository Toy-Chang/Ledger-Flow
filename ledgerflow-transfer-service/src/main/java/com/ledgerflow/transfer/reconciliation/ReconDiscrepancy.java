package com.ledgerflow.transfer.reconciliation;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("recon_discrepancies")
public class ReconDiscrepancy {
    public static final String OPEN = "OPEN";
    public static final String RESOLVED = "RESOLVED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long batchId;
    private LocalDate reconDate;
    private DiscrepancyType type;
    /** transfer number, or "ACC:{accountId}" for an account-level imbalance */
    private String refKey;
    private String orderStatus;
    private String postingStatus;
    private BigDecimal orderAmount;
    private BigDecimal postingAmount;
    private String detail;
    private String status;
    /** AUTO_SYNC_STATUS, AUTO_CLEARED, SYNC_STATUS, REVERSED, MANUAL_CLOSED */
    private String resolution;
    private String handledBy;
    private LocalDateTime handledAt;
    private String note;
    @Version
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
