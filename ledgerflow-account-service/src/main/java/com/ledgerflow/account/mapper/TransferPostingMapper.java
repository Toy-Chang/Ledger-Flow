package com.ledgerflow.account.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.account.entity.TransferPosting;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface TransferPostingMapper extends BaseMapper<TransferPosting> {
    @Select("SELECT * FROM transfer_postings WHERE transfer_no = #{transferNo}")
    TransferPosting selectByTransferNo(@Param("transferNo") String transferNo);

    @Select("SELECT * FROM transfer_postings WHERE transfer_no = #{transferNo} FOR UPDATE")
    TransferPosting selectByTransferNoForUpdate(@Param("transferNo") String transferNo);

    /** Keyset pagination for reconciliation downloads. */
    @Select("SELECT * FROM transfer_postings WHERE business_date = #{date} AND id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<TransferPosting> selectByBusinessDate(@Param("date") LocalDate date, @Param("afterId") long afterId,
                                               @Param("limit") int limit);
}
