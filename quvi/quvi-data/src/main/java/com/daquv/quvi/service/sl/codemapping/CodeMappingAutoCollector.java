package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Code Mapping 자동 수집 tick — 각 Universe 의 active main 에서 자동 수집이 켜진 매핑을 골라, 예약 시점이 지났으면
 * 사람이 누른 것과 같은 수집을 돌린다.
 *
 * <p>계약: <b>active main 의 시점만 돈다.</b> 시점은 정의와 함께 version 에 사는 값이라 branch 에서 바꾼 시점은
 * merge 된 뒤에 돈다 — branch 마다 돌리면 같은 수집 한 벌이 branch 수만큼 돈다.
 *
 * <p>계약: 다음 회차는 <b>마지막 수집(사람이 누른 것 포함) 뒤의 첫 예약 시점</b>이다. 서버가 내려가 있어 놓친
 * 회차는 몰아 돌리지 않고 한 번만 돈다. 한 번도 수집하지 않은 매핑은 켜진 다음 tick 에 한 번 돈다.
 *
 * <p>여러 instance: 회차는 수집 행의 마지막 수집 시각을 조건부 UPDATE 로 옮겨 잡는다 — 같은 회차를 둘이 보면 한쪽만
 * 잡는다. 둘이 같이 돌아도 값 교체는 수집 행 락으로 줄 서므로 값이 두 벌 남지는 않지만, 같은 수집 쿼리가 두 번 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingAutoCollector implements WorkHeldHere {

    private final UniverseRepository universeRepository;
    private final SlVersionService slVersionService;
    private final CodeMappingRepository codeMappingRepository;
    private final CodeCollectionRepository codeCollectionRepository;
    private final CodeMappingStatusService statusService;
    private final CodeMappingCollectionService collectionService;

    // 수집 하나가 tick 간격보다 길 수 있고 고객 DB 를 쓰므로, 공유 스케줄러 풀 밖 자기 스레드에서 돈다.
    private final OwnThreadTick thread = new OwnThreadTick("code-mapping-auto-collect");

    @Scheduled(fixedDelayString = "${quvi.code-mapping.auto-collect.tick-interval-ms:60000}",
            initialDelayString = "${quvi.code-mapping.auto-collect.initial-delay-ms:60000}")
    public void tick() {
        thread.submit(() -> runTick(LocalDateTime.now()));
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }

    // 회차는 수집 전에 잡혀, 도는 중에 멈추면 다음 예약 시점까지 다시 돌지 않는다. 잡기 직전도 빠지지 않게 tick 전체를 센다.
    @Override
    public long heldHere() {
        return thread.isRunning() ? 1 : 0;
    }

    /** @return 이번 tick 에 돈 수집 수 */
    int runTick(LocalDateTime now) {
        int ran = 0;
        for (Universe universe : universeRepository.findAll()) {
            // 해체 중인 범위는 수집 한 벌을 지우는 중이다 — 다시 채우지 않는다.
            if (universe.isDeleting()) continue;
            // 한 곳의 예외가 tick 을 빠져나가면 findAll 순서가 같아 매 tick 같은 자리에서 끊기고 뒤쪽은 계속 굶는다.
            try {
                ran += runUniverse(universe, now);
            } catch (RuntimeException e) {
                log.warn("[code-mapping-auto-collect] Universe 처리 실패 universeId={}: {}",
                        universe.getUniverseId(), e.getMessage());
            }
        }
        return ran;
    }

    private int runUniverse(Universe universe, LocalDateTime now) {
        Optional<LayerVersion> main = slVersionService.findMainVersionForUniverse(universe.getUniverseId());
        if (main.isEmpty()) return 0;
        int ran = 0;
        for (CodeMapping mapping : scheduledByCollection(main.get().getVersionId()).values()) {
            if (!writable(universe.getUniverseId())) return ran;
            try {
                if (runIfDue(mapping, now)) ran++;
            } catch (RuntimeException e) {
                log.warn("[code-mapping-auto-collect] 매핑 처리 실패 mappingId={}: {}", mapping.getId(), e.getMessage());
            }
        }
        return ran;
    }

    // 바퀴가 도는 사이 해체가 시작될 수 있다 — 표시가 서면 남은 매핑은 고객 DB 를 읽지 않는다.
    private boolean writable(Long universeId) {
        return universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isPresent();
    }

    /**
     * 수집 한 벌마다 매핑 하나 — 같은 쿼리·담당자를 든 매핑이 여럿이면 한 번만 돈다. 시점이 다르면 먼저 오는 것을
     * 따르지 않고 이름순 첫 매핑의 시점을 쓴다(한 벌에 시점이 둘인 것은 정의가 어긋난 것이라 고르지 않는다).
     */
    private Map<String, CodeMapping> scheduledByCollection(Long mainVersionId) {
        Map<String, CodeMapping> byFingerprint = new LinkedHashMap<>();
        List<CodeMapping> mappings = codeMappingRepository.findByVersionIdOrderByColumnHint(mainVersionId);
        for (CodeMapping m : mappings) {
            String fingerprint = CodeAutoValueStore.fingerprintOf(m);
            if (fingerprint == null || CollectionSchedule.isManual(m.getSchedule())) continue;
            byFingerprint.putIfAbsent(fingerprint, m);
        }
        return byFingerprint;
    }

    private boolean runIfDue(CodeMapping mapping, LocalDateTime now) {
        Long collectionId = statusService.ensureCollection(mapping.getUniverseId(), CodeAutoValueStore.fingerprintOf(mapping));
        CodeCollection collection = codeCollectionRepository.findById(collectionId).orElse(null);
        if (collection == null) return false;
        LocalDateTime seen = collection.getLastCollectedAt();
        LocalDateTime due = CollectionSchedule.nextAfter(mapping.getSchedule(), seen, now);
        if (due == null || due.isAfter(now)) return false;

        int claimed = seen == null
                ? codeCollectionRepository.claimFirst(collectionId, now)
                : codeCollectionRepository.claimAfter(collectionId, seen, now);
        if (claimed != 1) return false;

        try {
            collectionService.collect(mapping.getId(), null);
        } catch (Exception e) {
            // 사유는 수집이 수집 상태와 기록에 남겼다. 다음 회차는 예약대로 다시 돈다.
            String dbRefusal = DbRefusalText.loggableShape(e);
            log.warn("[code-mapping-auto-collect] 수집 실패 mappingId={}: {}", mapping.getId(),
                    dbRefusal != null ? dbRefusal : e.getMessage());
        }
        return true;
    }
}
