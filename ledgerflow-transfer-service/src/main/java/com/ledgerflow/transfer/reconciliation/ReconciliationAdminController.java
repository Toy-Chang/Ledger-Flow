package com.ledgerflow.transfer.reconciliation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ledgerflow.common.api.ApiResponse;
import com.ledgerflow.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/v1/admin/reconciliation")
public class ReconciliationAdminController {
    private final ReconciliationService reconciliationService;
    private final DiscrepancyService discrepancyService;
    private final ReconBatchMapper batchMapper;
    private final ReconDiscrepancyMapper discrepancyMapper;

    @Operation(summary = "Run reconciliation for a business date")
    @PostMapping("/runs")
    public ApiResponse<ReconBatch> run(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                       @AuthenticationPrincipal CurrentUser user) {
        return ApiResponse.success(reconciliationService.run(date, user.username()));
    }

    @Operation(summary = "List reconciliation runs of a date")
    @GetMapping("/runs")
    public ApiResponse<List<ReconBatch>> runs(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(batchMapper.selectList(new LambdaQueryWrapper<ReconBatch>()
                .eq(ReconBatch::getReconDate, date).orderByDesc(ReconBatch::getId)));
    }

    @Operation(summary = "List discrepancies")
    @GetMapping("/discrepancies")
    public ApiResponse<IPage<ReconDiscrepancy>> discrepancies(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") @Min(1) long page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return ApiResponse.success(discrepancyMapper.selectPage(Page.of(page, size), new LambdaQueryWrapper<ReconDiscrepancy>()
                .eq(date != null, ReconDiscrepancy::getReconDate, date)
                .eq(status != null, ReconDiscrepancy::getStatus, status)
                .orderByDesc(ReconDiscrepancy::getId)));
    }

    @Operation(summary = "Resolve a discrepancy: SYNC_STATUS, REVERSE_POSTING or CLOSE")
    @PostMapping("/discrepancies/{id}/resolve")
    public ApiResponse<ReconDiscrepancy> resolve(@PathVariable Long id, @Valid @RequestBody ResolveRequest request,
                                                 @AuthenticationPrincipal CurrentUser user) {
        return ApiResponse.success(discrepancyService.resolve(id, request.action(), request.note(), user.username()));
    }

    public record ResolveRequest(@NotNull DiscrepancyService.Action action, @Size(max = 255) String note) {
    }
}
