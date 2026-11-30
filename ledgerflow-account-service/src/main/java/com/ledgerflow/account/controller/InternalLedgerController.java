package com.ledgerflow.account.controller;

import com.ledgerflow.account.entity.TransferPosting;
import com.ledgerflow.account.mapper.TransferPostingMapper;
import com.ledgerflow.account.service.LedgerIntegrityService;
import com.ledgerflow.account.service.TransferPostingService;
import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.common.internal.ReversalRequest;
import com.ledgerflow.common.event.TransferCommandEvent;
import org.springframework.dao.DuplicateKeyException;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Service-to-service API used by the Transfer Service. Protected by the internal token, not by user JWTs. */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/v1")
public class InternalLedgerController {
    private final TransferPostingMapper postingMapper;
    private final TransferPostingService postingService;
    private final LedgerIntegrityService integrityService;

    @Operation(summary = "Look up the posting of a transfer (recovery query-back)")
    @GetMapping("/postings/{transferNo}")
    public ApiResponse<PostingView> posting(@PathVariable String transferNo) {
        TransferPosting posting = postingMapper.selectByTransferNo(transferNo);
        if (posting == null) {
            throw new BusinessException(ErrorCode.POSTING_NOT_FOUND);
        }
        return ApiResponse.success(toView(posting));
    }

    @Operation(summary = "Postings of one business date, keyset-paginated by id (reconciliation download)")
    @GetMapping("/postings")
    public ApiResponse<List<PostingView>> postings(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "500") @Min(1) @Max(1000) int limit) {
        return ApiResponse.success(postingMapper.selectByBusinessDate(businessDate, afterId, limit).stream()
                .map(InternalLedgerController::toView).toList());
    }

    @Operation(summary = "Check ledger invariants")
    @GetMapping("/ledger/integrity")
    public ApiResponse<LedgerIntegrityReport> integrity() {
        return ApiResponse.success(integrityService.check());
    }

    @Operation(summary = "Reverse a posted transfer (reconciliation compensation)")
    @PostMapping("/postings/{transferNo}/reversal")
    public ApiResponse<PostingView> reverse(@PathVariable String transferNo, @Valid @RequestBody ReversalRequest request) {
        return ApiResponse.success(toView(postingService.reverse(transferNo, request)));
    }

    @Operation(summary = "Fence a never-posted transfer as REJECTED (operator cancellation)")
    @PostMapping("/postings/{transferNo}/cancellation")
    public ApiResponse<PostingView> cancel(@PathVariable String transferNo, @RequestBody TransferCommandEvent command) {
        if (!transferNo.equals(command.transferNo())) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "transferNo mismatch");
        }
        try {
            return ApiResponse.success(toView(postingService.cancel(command)));
        } catch (DuplicateKeyException raced) {
            // A command posted the transfer concurrently; its result wins.
            return ApiResponse.success(toView(postingMapper.selectByTransferNo(transferNo)));
        }
    }

    static PostingView toView(TransferPosting p) {
        return new PostingView(p.getId(), p.getTransferNo(), p.getFromAccountId(), p.getToAccountId(), p.getAmount(),
                p.getStatus().name(), p.getRejectCode(), p.getRejectReason(), p.getBusinessDate(), p.getPostedAt(),
                p.getReversedAt());
    }
}
