package com.ledgerflow.messaging.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.messaging.domain.OutboxEvent;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {
    /**
     * Claims due events. SKIP LOCKED lets several relay instances work in parallel without sending the same row
     * twice in the same moment; the claim lasts until the surrounding transaction ends.
     */
    @Select("SELECT * FROM outbox_events WHERE status = 'NEW' AND next_attempt_at <= #{now} "
            + "ORDER BY id LIMIT #{limit} FOR UPDATE SKIP LOCKED")
    List<OutboxEvent> lockDueEvents(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM outbox_events WHERE status = 'NEW'")
    long countPending();

    @Update("UPDATE outbox_events SET status = 'NEW', attempts = 0, next_attempt_at = #{now}, last_error = NULL "
            + "WHERE id = #{id} AND status = 'FAILED'")
    int resetFailed(@Param("id") Long id, @Param("now") LocalDateTime now);
}
