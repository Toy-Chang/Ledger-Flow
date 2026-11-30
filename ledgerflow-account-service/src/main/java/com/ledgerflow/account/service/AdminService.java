package com.ledgerflow.account.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ledgerflow.account.dto.response.AccountResponse;
import com.ledgerflow.account.dto.response.AuditLogResponse;
import com.ledgerflow.account.dto.response.UserResponse;

public interface AdminService {
    IPage<UserResponse> listUsers(long page, long size);

    IPage<AccountResponse> listAccounts(long page, long size);

    IPage<AuditLogResponse> listAuditLogs(long page, long size);
}
