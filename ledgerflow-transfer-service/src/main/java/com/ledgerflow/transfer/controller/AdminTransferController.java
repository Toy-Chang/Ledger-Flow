package com.ledgerflow.transfer.controller;

import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.security.CurrentUser;
import com.ledgerflow.transfer.recovery.TransferRecoveryService;
import io.swagger.v3.oas.annotations.Operation;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/transfers")
public class AdminTransferController {
    private final TransferRecoveryService recoveryService;

    @Operation(summary = "Run one recovery round now")
    @PostMapping("/recovery")
    public ApiResponse<TransferRecoveryService.RecoveryReport> recover() {
        return ApiResponse.success(recoveryService.recoverOnce());
    }

    @Operation(summary = "Re-check a transfer against the ledger and apply the posting result if one exists")
    @PostMapping("/{transferNo}/recheck")
    public ApiResponse<Map<String, String>> recheck(@PathVariable String transferNo, @AuthenticationPrincipal CurrentUser user) {
        log.info("Transfer recheck transferNo={} by={}", transferNo, user.username());
        return ApiResponse.success(Map.of("action", recoveryService.recheck(transferNo).name()));
    }

    @Operation(summary = "Cancel a MANUAL_REVIEW transfer (fences the ledger first)")
    @PostMapping("/{transferNo}/cancel")
    public ApiResponse<Map<String, String>> cancel(@PathVariable String transferNo, @AuthenticationPrincipal CurrentUser user) {
        log.warn("Transfer cancel transferNo={} by={}", transferNo, user.username());
        return ApiResponse.success(Map.of("action", recoveryService.cancel(transferNo).name()));
    }
}
