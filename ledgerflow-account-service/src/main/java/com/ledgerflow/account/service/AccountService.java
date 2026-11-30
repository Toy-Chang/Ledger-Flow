package com.ledgerflow.account.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ledgerflow.account.dto.request.CreateAccountRequest;
import com.ledgerflow.account.dto.request.TransactionRequest;
import com.ledgerflow.account.dto.response.AccountResponse;
import com.ledgerflow.account.dto.response.TransactionResponse;
import com.ledgerflow.account.enums.TransactionType;
import com.ledgerflow.common.security.CurrentUser;
import java.time.LocalDateTime;

public interface AccountService {
    AccountResponse createAccount(CreateAccountRequest request, CurrentUser user);

    IPage<AccountResponse> listAccounts(long page, long size, CurrentUser user);

    AccountResponse getAccount(Long id, CurrentUser user);

    TransactionResponse deposit(Long accountId, TransactionRequest request, CurrentUser user);

    TransactionResponse withdraw(Long accountId, TransactionRequest request, CurrentUser user);

    IPage<TransactionResponse> listTransactions(Long accountId, long page, long size, TransactionType type,
                                                LocalDateTime startTime, LocalDateTime endTime, CurrentUser user);
}
