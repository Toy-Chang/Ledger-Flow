package com.ledgerflow.messaging.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.messaging.domain.ConsumeLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ConsumeLogMapper extends BaseMapper<ConsumeLog> {
}
