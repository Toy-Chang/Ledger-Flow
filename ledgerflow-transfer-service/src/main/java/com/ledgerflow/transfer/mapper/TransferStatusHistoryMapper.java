package com.ledgerflow.transfer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.transfer.domain.TransferStatusHistory;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TransferStatusHistoryMapper extends BaseMapper<TransferStatusHistory> {
}
