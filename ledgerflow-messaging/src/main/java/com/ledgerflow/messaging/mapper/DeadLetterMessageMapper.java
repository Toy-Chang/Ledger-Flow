package com.ledgerflow.messaging.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.messaging.domain.DeadLetterMessage;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DeadLetterMessageMapper extends BaseMapper<DeadLetterMessage> {
    /** A redriven message that fails again goes back to NEW so it is visible to operators again. */
    @Update("UPDATE dead_letter_messages SET status = 'NEW', reconsume_times = #{reconsumeTimes}, last_error = #{lastError}, "
            + "updated_at = #{now} WHERE consumer_group = #{group} AND event_id = #{eventId}")
    int reopen(@Param("group") String group, @Param("eventId") String eventId, @Param("reconsumeTimes") int reconsumeTimes,
               @Param("lastError") String lastError, @Param("now") LocalDateTime now);

    @Update("UPDATE dead_letter_messages SET status = #{to}, handled_by = #{operator}, note = #{note}, handled_at = #{now}, "
            + "updated_at = #{now} WHERE id = #{id} AND status = 'NEW'")
    int close(@Param("id") Long id, @Param("to") String to, @Param("operator") String operator,
              @Param("note") String note, @Param("now") LocalDateTime now);
}
