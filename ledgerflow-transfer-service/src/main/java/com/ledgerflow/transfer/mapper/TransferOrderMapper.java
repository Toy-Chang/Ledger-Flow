package com.ledgerflow.transfer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.transfer.domain.TransferOrder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TransferOrderMapper extends BaseMapper<TransferOrder> {
    @Select("SELECT * FROM transfer_orders WHERE transfer_no = #{transferNo}")
    TransferOrder selectByTransferNo(@Param("transferNo") String transferNo);

    @Select("SELECT * FROM transfer_orders WHERE initiator_user_id = #{userId} AND request_id = #{requestId}")
    TransferOrder selectByRequest(@Param("userId") Long userId, @Param("requestId") String requestId);

    /** Compare-and-set on status: the only way an order's status changes. */
    @Update("UPDATE transfer_orders SET status = #{to}, fail_code = #{failCode}, fail_reason = #{failReason}, "
            + "completed_at = #{completedAt}, updated_at = #{now}, version = version + 1 "
            + "WHERE transfer_no = #{transferNo} AND status = #{from}")
    int compareAndSetStatus(@Param("transferNo") String transferNo, @Param("from") String from, @Param("to") String to,
                            @Param("failCode") String failCode, @Param("failReason") String failReason,
                            @Param("completedAt") LocalDateTime completedAt, @Param("now") LocalDateTime now);

    @Update("UPDATE transfer_orders SET dispatch_count = dispatch_count + 1, updated_at = #{now}, version = version + 1 "
            + "WHERE transfer_no = #{transferNo} AND status = 'PENDING' AND dispatch_count = #{expected}")
    int claimRedispatch(@Param("transferNo") String transferNo, @Param("expected") int expected,
                        @Param("now") LocalDateTime now);

    @Select("SELECT * FROM transfer_orders WHERE status = 'PENDING' AND updated_at < #{before} "
            + "ORDER BY updated_at LIMIT #{limit}")
    List<TransferOrder> selectStalePending(@Param("before") LocalDateTime before, @Param("limit") int limit);

    @Select("SELECT * FROM transfer_orders WHERE business_date = #{date} AND id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<TransferOrder> selectByBusinessDate(@Param("date") LocalDate date, @Param("afterId") long afterId,
                                             @Param("limit") int limit);
}
