package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document Index 정합 한 바퀴 — 거둔 문장 반영 → 열거(새 문서 세우기·사라진 문서 은퇴) → name·description 쓰기.
 * 주기 발화·main 이 바뀐 직후·사람이 누른 즉시 실행이 <b>같은 경로</b>를 탄다. 관측은 Universe 마다 active main 의 문장만 따른다.
 *
 * <p><b>멀티인스턴스 single-flight</b>: sentinel lease 를 잡은 한 주체만 돈다. 못 잡으면 아무것도 하지 않고 empty 를 돌려준다 —
 * 다른 주체가 이미 돌고 있어 같은 정합이 둘 겹치지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentRefreshRunner {

    private final DocumentIndexService indexService;
    private final DocumentReconcileService reconcileService;
    private final DocumentVersions versions;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final DocumentQueryRepository queryRepository;
    private final UniverseRepository universeRepository;
    private final DocumentRepository documentRepository;

    /** lease 유효 기간(초) — 문장 하나를 덮고 문장마다 연장된다. 만료돼도 이어 받는 쪽이 PENDING 문서부터 이어 쓴다. */
    @Value("${quvi.document.index.lease-seconds:1800}")
    private long leaseSeconds;

    /** main 이 바뀐 직후의 정합을 맡기는 실행기 — 호출을 막지 않는다. 한 줄로 직렬이라 같은 정합이 둘 겹치지 않는다. */
    private final ExecutorService async = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "document-index-async");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 문장이나 서 있는 문서가 있는 모든 Universe 를 한 바퀴 — lease 는 바퀴 처음에 한 번 잡고 문장마다 연장한다. 연장이
     * 실패하면(다른 주체가 인계했다) 거기서 멈추고 남은 것은 다음 바퀴가 맡는다.
     *
     * @return 한 문장도 못 돌았으면 empty
     */
    public Optional<DocumentIndexService.Refreshed> runAll() {
        List<Long> writable = Universe.writableIds(universeRepository.findAll());
        Set<Long> universes = new TreeSet<>();
        for (DocumentQuery query : queryRepository.findAll()) {
            universes.add(query.getUniverseId());
        }
        universes.retainAll(writable);
        // 마지막 문장 행이 어느 Version 에도 남지 않은 Universe 도 돈다 — 문장만 보고 고르면 거둔 문장의 문서가 은퇴하지 못한 채
        // 검색에 남는다(merge 직후의 정합이 lease 를 못 잡았거나 실패했으면 그 뒤로 영영).
        for (Long universeId : writable) {
            if (!universes.contains(universeId) && documentRepository.countByUniverseIdAndRetiredAtIsNull(universeId) > 0) {
                universes.add(universeId);
            }
        }
        return withLease(instanceId -> {
            DocumentIndexService.Refreshed total = null;
            for (Long universeId : universes) {
                Optional<DocumentIndexService.Refreshed> one = cycle(universeId, false, instanceId);
                if (one.isEmpty()) {
                    break;
                }
                total = total == null ? one.get() : total.plus(one.get());
            }
            return Optional.ofNullable(total);
        });
    }

    /** main 이 바뀌었다(merge·revert) — 그 Universe 를 뒤에서 한 바퀴. 못 시작하거나 실패하면 다음 주기가 맡는다. */
    public void requestRefresh(Long universeId) {
        async.submit(() -> {
            try {
                runUniverse(universeId, false);
            } catch (RuntimeException e) {
                log.warn("[document-index] main 변경 후 정합 실패 universeId={}: {}", universeId, e.getMessage());
            }
        });
    }

    /** Universe 하나 — 거둔 문장을 반영하고 active main 의 문장을 차례로. 다른 주체가 돌고 있으면 empty. */
    public Optional<DocumentIndexService.Refreshed> runUniverse(Long universeId, boolean force) {
        return withLease(instanceId -> cycle(universeId, force, instanceId));
    }

    /** active main 의 문장 하나를 지금 — 사람이 누른 즉시 실행이라 실패한 문서도 다시 쓴다. 다른 주체가 돌고 있으면 empty. */
    public Optional<DocumentIndexService.Refreshed> run(DocumentQuery mainQuery) {
        return withLease(instanceId -> Optional.of(indexService.refresh(mainQuery, true)));
    }

    /** lease 를 쥔 채 호출한다. 연장이 실패하면 거기까지 한 것을, 거둔 문장 반영 전에 실패했으면 empty 를 돌려준다. */
    private Optional<DocumentIndexService.Refreshed> cycle(Long universeId, boolean force, String instanceId) {
        Long main = versions.activeMain(universeId).orElse(null);
        if (main == null) {
            return Optional.of(DocumentIndexService.Refreshed.none());
        }
        if (!writable(universeId)) {
            return Optional.of(DocumentIndexService.Refreshed.none());
        }
        if (!renew(instanceId)) {
            return Optional.empty();
        }
        int retired = reconcileService.reconcileWithdrawals(universeId);
        DocumentIndexService.Refreshed total = new DocumentIndexService.Refreshed(0, 0, retired, 0, 0, false);
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(main)) {
            // 바퀴가 도는 사이 해체가 시작될 수 있다 — 그 뒤에 선 문서는 이미 지난 단계에 남아 재실행이 끝나도 지워지지 않는다.
            if (!writable(universeId)) {
                return Optional.of(total);
            }
            if (!renew(instanceId)) {
                return Optional.of(total);
            }
            total = total.plus(indexService.refresh(query, force));
        }
        return Optional.of(total);
    }

    private boolean writable(Long universeId) {
        return universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isPresent();
    }

    // 놓았다 다시 잡지 않고 연장한다 — 다시 잡기는 소유자를 보지 않아, 다른 주체가 문장 사이에 끼어든 것을 놓치고 둘이 번갈아 돈다.
    private boolean renew(String instanceId) {
        if (lockService.tryRenew(SchedulerLock.LOCK_DOCUMENT_INDEX, instanceId, leaseSeconds)) {
            return true;
        }
        log.info("[document-index] lease 를 잃어 이번 바퀴를 멈춘다 — 다른 주체가 남은 문장을 잇는다");
        return false;
    }

    private Optional<DocumentIndexService.Refreshed> withLease(
            Function<String, Optional<DocumentIndexService.Refreshed>> work) {
        String instanceId = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_DOCUMENT_INDEX, instanceId, leaseSeconds)) {
            return Optional.empty();
        }
        try {
            return work.apply(instanceId);
        } finally {
            lockService.release(SchedulerLock.LOCK_DOCUMENT_INDEX, instanceId);
        }
    }
}
