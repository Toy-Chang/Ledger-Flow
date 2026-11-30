package com.ledgerflow.transfer.reconciliation;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("recon_batches")
public class ReconBatch {
    @TableId(type = IdType.AUTO)
    private Long id;
    private LocalDate reconDate;
    /** RUNNING / COMPLETED / FAILED */
    private String status;
    private Integer orderCount;
    private Integer postingCount;
    private Integer matchedCount;
    private Integer discrepancyCount;
    private Integer autoResolvedCount;
    private String triggeredBy;
    private String error;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
