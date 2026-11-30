package com.ledgerflow.transfer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("transfer_status_history")
public class TransferStatusHistory {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String transferNo;
    private String fromStatus;
    private String toStatus;
    private String reason;
    private String traceId;
    private LocalDateTime createdAt;
}
