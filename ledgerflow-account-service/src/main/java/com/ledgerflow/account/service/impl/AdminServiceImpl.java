package com.ledgerflow.account.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ledgerflow.account.dto.response.AccountResponse;
import com.ledgerflow.account.dto.response.AuditLogResponse;
import com.ledgerflow.account.dto.response.UserResponse;
import com.ledgerflow.account.entity.Account;
import com.ledgerflow.account.entity.AuditLog;
import com.ledgerflow.account.entity.User;
import com.ledgerflow.account.mapper.AccountMapper;
import com.ledgerflow.account.mapper.AuditLogMapper;
import com.ledgerflow.account.mapper.UserMapper;
import com.ledgerflow.account.service.AdminService;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ledgerflow.account.entity.Role;
import com.ledgerflow.account.entity.UserRole;
import com.ledgerflow.account.mapper.RoleMapper;
import com.ledgerflow.account.mapper.UserRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminServiceImpl implements AdminService {
    private final UserMapper userMapper;
    private final AccountMapper accountMapper;
    private final AuditLogMapper auditLogMapper;
    private final UserRoleMapper userRoleMapper;
    private final RoleMapper roleMapper;

    @Override
    public IPage<UserResponse> listUsers(long page, long size) {
        // CoreLedger returned an empty role list here (B6); roles are now loaded per page.
        IPage<User> users = userMapper.selectPage(Page.of(page, size),
                new LambdaQueryWrapper<User>().orderByAsc(User::getId));
        Map<Long, List<String>> roles = rolesOf(users.getRecords().stream().map(User::getId).toList());
        return users.convert(user -> AuthServiceImpl.toUserResponse(user, roles.getOrDefault(user.getId(), List.of())));
    }

    @Override
    public IPage<AccountResponse> listAccounts(long page, long size) {
        return accountMapper.selectPage(Page.of(page, size),
                new LambdaQueryWrapper<Account>().orderByAsc(Account::getId)).convert(this::toAccountResponse);
    }

    @Override
    public IPage<AuditLogResponse> listAuditLogs(long page, long size) {
        return auditLogMapper.selectPage(Page.of(page, size),
                new LambdaQueryWrapper<AuditLog>().orderByDesc(AuditLog::getId)).convert(this::toAuditLogResponse);
    }

    private Map<Long, List<String>> rolesOf(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<UserRole> relations = userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>().in(UserRole::getUserId, userIds));
        if (relations.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> roleCodes = roleMapper.selectBatchIds(relations.stream().map(UserRole::getRoleId).distinct().toList())
                .stream().collect(Collectors.toMap(Role::getId, Role::getRoleCode));
        return relations.stream().collect(Collectors.groupingBy(UserRole::getUserId,
                Collectors.mapping(r -> roleCodes.get(r.getRoleId()), Collectors.toList())));
    }

    private AccountResponse toAccountResponse(Account account) {
        return new AccountResponse(account.getId(), account.getAccountNo(), account.getUserId(), account.getAccountName(),
                account.getBalance(), account.getStatus().name(), account.getVersion(), account.getCreatedAt(), account.getUpdatedAt());
    }

    private AuditLogResponse toAuditLogResponse(AuditLog log) {
        return new AuditLogResponse(log.getId(), log.getUserId(), log.getUsername(), log.getOperation(), log.getResource(),
                log.getRequestMethod(), log.getRequestUri(), log.getRequestIp(), log.getRequestId(), log.getResult(), log.getCreatedAt());
    }
}
