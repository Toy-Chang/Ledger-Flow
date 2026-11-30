package com.ledgerflow.transfer.reconciliation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.transfer.client.AccountLedgerClient;
import com.ledgerflow.transfer.config.TransferProperties;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.mapper.TransferOrderMapper;
import com.ledgerflow.transfer.service.TransferStateMachine;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * End-of-day reconciliation for one business date: transfer orders (own DB) vs ledger postings (account service
 * internal API) plus the ledger integrity check. Re-running a date is safe: discrepancies are unique per
 * (date, type, refKey), and OPEN ones that no longer appear are closed as AUTO_CLEARED.
 */
@Slf4j
@Service
public class ReconciliationService {
    private static final int PAGE = 500;

    private final TransferOrderMapper orderMapper;
    private final AccountLedgerClient ledgerClient;
    private final ReconBatchMapper batchMapper;
    private final ReconDiscrepancyMapper discrepancyMapper;
    private final TransferStateMachine stateMachine;
    private final StringRedisTemplate redisTemplate;
    private final ZoneId businessZone;
    private final ReconciliationComparator comparator = new ReconciliationComparator();

    public ReconciliationService(TransferOrderMapper orderMapper, AccountLedgerClient ledgerClient,
                                 ReconBatchMapper batchMapper, ReconDiscrepancyMapper discrepancyMapper,
                                 TransferStateMachine stateMachine, StringRedisTemplate redisTemplate,
                                 TransferProperties properties) {
        this.orderMapper = orderMapper;
        this.ledgerClient = ledgerClient;
        this.batchMapper = batchMapper;
        this.discrepancyMapper = discrepancyMapper;
        this.stateMachine = stateMachine;
        this.redisTemplate = redisTemplate;
        this.businessZone = ZoneId.of(properties.businessZone());
    }

    /** 01:30 business time, reconciles the previous business date. */
    @Scheduled(cron = "${ledgerflow.reconciliation.cron:0 30 1 * * *}", zone = "${ledgerflow.transfer.business-zone:Asia/Shanghai}")
    public void scheduledRun() {
        try {
            run(LocalDate.now(businessZone).minusDays(1), "scheduler");
        } catch (RuntimeException ex) {
            log.error("Scheduled reconciliation failed: {}", ex.getMessage());
        }
    }

    public ReconBatch run(LocalDate date, String triggeredBy) {
        String lockKey = "lock:recon:" + date;
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, triggeredBy, Duration.ofMinutes(30));
        if (!Boolean.TRUE.equals(locked)) {
            throw new BusinessException(ErrorCode.RECON_IN_PROGRESS);
        }
        ReconBatch batch = new ReconBatch();
        batch.setReconDate(date);
        batch.setStatus("RUNNING");
        batch.setTriggeredBy(triggeredBy);
        batch.setStartedAt(LocalDateTime.now());
        batchMapper.insert(batch);
        try {
            List<TransferOrder> orders = loadOrders(date);
            List<PostingView> postings = loadPostings(date);
            LedgerIntegrityReport integrity = ledgerClient.integrity();
            ReconciliationComparator.Result result = comparator.compare(orders, postings, integrity);

            int autoResolved = 0;
            Set<String> seen = new HashSet<>();
            for (ReconciliationComparator.Finding finding : result.findings()) {
                seen.add(finding.type() + "|" + finding.refKey());
                ReconDiscrepancy discrepancy = upsert(batch, finding);
                if (finding.autoTarget() != null && ReconDiscrepancy.OPEN.equals(discrepancy.getStatus())
                        && autoResolve(discrepancy, finding)) {
                    autoResolved++;
                }
            }
            clearVanished(date, seen);

            batch.setOrderCount(orders.size());
            batch.setPostingCount(postings.size());
            batch.setMatchedCount(result.matched());
            batch.setDiscrepancyCount(result.findings().size());
            batch.setAutoResolvedCount(autoResolved);
            batch.setStatus("COMPLETED");
            batch.setFinishedAt(LocalDateTime.now());
            batchMapper.updateById(batch);
            log.info("Reconciliation {} completed orders={} postings={} matched={} discrepancies={} autoResolved={}",
                    date, orders.size(), postings.size(), result.matched(), result.findings().size(), autoResolved);
            return batch;
        } catch (RuntimeException ex) {
            batch.setStatus("FAILED");
            batch.setError(ex.getMessage() == null ? ex.getClass().getSimpleName()
                    : ex.getMessage().substring(0, Math.min(500, ex.getMessage().length())));
            batch.setFinishedAt(LocalDateTime.now());
            batchMapper.updateById(batch);
            throw ex;
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    private List<TransferOrder> loadOrders(LocalDate date) {
        List<TransferOrder> all = new ArrayList<>();
        long afterId = 0;
        List<TransferOrder> page;
        do {
            page = orderMapper.selectByBusinessDate(date, afterId, PAGE);
            all.addAll(page);
            if (!page.isEmpty()) {
                afterId = page.get(page.size() - 1).getId();
            }
        } while (page.size() == PAGE);
        return all;
    }

    private List<PostingView> loadPostings(LocalDate date) {
        List<PostingView> all = new ArrayList<>();
        long afterId = 0;
        List<PostingView> page;
        do {
            page = ledgerClient.postings(date, afterId, PAGE);
            all.addAll(page);
            if (!page.isEmpty()) {
                afterId = page.get(page.size() - 1).id();
            }
        } while (page.size() == PAGE);
        return all;
    }

    private ReconDiscrepancy upsert(ReconBatch batch, ReconciliationComparator.Finding f) {
        LocalDateTime now = LocalDateTime.now();
        ReconDiscrepancy d = new ReconDiscrepancy();
        d.setBatchId(batch.getId());
        d.setReconDate(batch.getReconDate());
        d.setType(f.type());
        d.setRefKey(f.refKey());
        d.setOrderStatus(f.orderStatus());
        d.setPostingStatus(f.postingStatus());
        d.setOrderAmount(f.orderAmount());
        d.setPostingAmount(f.postingAmount());
        d.setDetail(f.detail());
        d.setStatus(ReconDiscrepancy.OPEN);
        d.setVersion(0);
        d.setCreatedAt(now);
        d.setUpdatedAt(now);
        try {
            discrepancyMapper.insert(d);
            return d;
        } catch (DuplicateKeyException existing) {
            ReconDiscrepancy current = discrepancyMapper.selectOne(new LambdaQueryWrapper<ReconDiscrepancy>()
                    .eq(ReconDiscrepancy::getReconDate, batch.getReconDate())
                    .eq(ReconDiscrepancy::getType, f.type())
                    .eq(ReconDiscrepancy::getRefKey, f.refKey()));
            if ("AUTO_CLEARED".equals(current.getResolution())) {
                // It had disappeared and is back: open it again.
                current.setStatus(ReconDiscrepancy.OPEN);
                current.setResolution(null);
                current.setBatchId(batch.getId());
                current.setDetail(f.detail());
                current.setUpdatedAt(now);
                discrepancyMapper.updateById(current);
            }
            return current;
        }
    }

    /** Safe automatic fix: the ledger holds a final answer and the order is still open. No money moves. */
    private boolean autoResolve(ReconDiscrepancy d, ReconciliationComparator.Finding f) {
        TransferStateMachine.Transition t = stateMachine.transit(f.refKey(), f.autoTarget(), null, null,
                "reconciliation auto sync");
        if (!t.changed() && t.current() != f.autoTarget()) {
            return false;
        }
        d.setStatus(ReconDiscrepancy.RESOLVED);
        d.setResolution("AUTO_SYNC_STATUS");
        d.setHandledBy("system");
        d.setHandledAt(LocalDateTime.now());
        d.setUpdatedAt(LocalDateTime.now());
        return discrepancyMapper.updateById(d) == 1;
    }

    private void clearVanished(LocalDate date, Set<String> seen) {
        List<ReconDiscrepancy> open = discrepancyMapper.selectList(new LambdaQueryWrapper<ReconDiscrepancy>()
                .eq(ReconDiscrepancy::getReconDate, date).eq(ReconDiscrepancy::getStatus, ReconDiscrepancy.OPEN));
        for (ReconDiscrepancy d : open) {
            if (!seen.contains(d.getType() + "|" + d.getRefKey())) {
                d.setStatus(ReconDiscrepancy.RESOLVED);
                d.setResolution("AUTO_CLEARED");
                d.setHandledBy("system");
                d.setHandledAt(LocalDateTime.now());
                d.setUpdatedAt(LocalDateTime.now());
                discrepancyMapper.updateById(d);
            }
        }
    }
}
