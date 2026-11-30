package com.ledgerflow.account.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ledgerflow.account.entity.Account;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AccountMapper extends BaseMapper<Account> {
    /** Row lock for transfer postings; callers lock accounts in ascending id order to avoid deadlocks. */
    @Select("SELECT * FROM accounts WHERE id = #{id} FOR UPDATE")
    Account selectForUpdate(@Param("id") Long id);
}
