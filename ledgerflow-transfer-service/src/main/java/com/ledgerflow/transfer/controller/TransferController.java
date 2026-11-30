package com.ledgerflow.transfer.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.security.CurrentUser;
import com.ledgerflow.transfer.domain.TransferStatus;
import com.ledgerflow.transfer.dto.CreateTransferRequest;
import com.ledgerflow.transfer.dto.TransferResponse;
import com.ledgerflow.transfer.service.TransferService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/transfers")
public class TransferController {
    private final TransferService transferService;

    /** 202 for a new order (posting is asynchronous); 200 when the same requestId is replayed. */
    @Operation(summary = "Create a transfer between two internal accounts")
    @PostMapping
    public ResponseEntity<ApiResponse<TransferResponse>> create(@Valid @RequestBody CreateTransferRequest request,
                                                                @AuthenticationPrincipal CurrentUser user) {
        TransferService.CreateResult result = transferService.create(request, user);
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(ApiResponse.success(TransferResponse.of(result.order())));
    }

    @Operation(summary = "Get a transfer")
    @GetMapping("/{transferNo}")
    public ApiResponse<TransferResponse> get(@PathVariable String transferNo, @AuthenticationPrincipal CurrentUser user) {
        return ApiResponse.success(TransferResponse.of(transferService.get(transferNo, user)));
    }

    @Operation(summary = "List transfers (own transfers; admins see all)")
    @GetMapping
    public ApiResponse<IPage<TransferResponse>> list(@RequestParam(required = false) TransferStatus status,
                                                     @RequestParam(defaultValue = "1") @Min(1) long page,
                                                     @RequestParam(defaultValue = "10") @Min(1) @Max(100) long size,
                                                     @AuthenticationPrincipal CurrentUser user) {
        return ApiResponse.success(transferService.list(status, page, size, user).convert(TransferResponse::of));
    }
}
