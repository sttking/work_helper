package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * 방치된 branch 를 운영자가 정한 규칙으로 닫는다 — 규칙은 범위(Universe)마다 "며칠 안 썼으면" 하나다.
 *
 * <p><b>규칙이 없으면 아무것도 닫지 않는다.</b> 기본값이 없다 — 칸이 없는 범위, 읽을 수 없는 칸은 모두 꺼짐이다. 잘못 읽은
 * 값으로 닫는 쪽이 못 닫는 쪽보다 비싸다.
 *
 * <p>닫는 것은 상태만 바꾼다(정의 data 는 남고 다시 열 수 있다). 지우는 일은 이 클래스가 하지 않는다.
 *
 * <p>계약: 닫을 때 방치 판정을 DB 가 다시 잰다({@link LayerVersionRepository#closeIfIdle}) — 후보를 읽은 뒤 누가 썼으면
 * 닫히지 않는다. 인스턴스가 둘이어도 같은 branch 를 두 번 닫을 수 없어 별도 lease 를 두지 않는다.
 */
@Slf4j
@Service
public class SlBranchIdleService {

    private final UniverseConfigRepository universeConfigRepository;
    private final LayerVersionRepository versionRepository;
    private final UniverseRepository universeRepository;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transaction;
    private final long intervalMs;

    public SlBranchIdleService(UniverseConfigRepository universeConfigRepository,
                               LayerVersionRepository versionRepository,
                               UniverseRepository universeRepository, AuditLogService auditLogService,
                               PlatformTransactionManager transactionManager,
                               @Value("${quvi.branch.auto-close.interval-ms:86400000}") long intervalMs) {
        this.universeConfigRepository = universeConfigRepository;
        this.versionRepository = versionRepository;
        this.universeRepository = universeRepository;
        this.auditLogService = auditLogService;
        this.transaction = new TransactionTemplate(transactionManager);
        this.intervalMs = intervalMs;
    }

    /** 이 범위의 방치 일수. 규칙이 없으면 {@code null} — 자동으로 닫지 않는다. */
    @Transactional(readOnly = true)
    public Integer idleDaysOf(Long universeId) {
        return universeId == null ? null : universeConfigRepository.findById(universeId)
                .map(UniverseConfig::getBranchAutoCloseDays).filter(days -> days >= 1).orElse(null);
    }

    /** 정리 주기 — 스케줄러와 같은 설정을 읽는다. */
    public long intervalMs() {
        return intervalMs;
    }

    /** 마지막으로 이 범위를 훑은 시각. 규칙을 쓴 뒤 아직 한 번도 안 훑었으면 {@code null}. */
    @Transactional(readOnly = true)
    public LocalDateTime lastSweptAtOf(Long universeId) {
        return universeId == null ? null : universeConfigRepository.findById(universeId)
                .map(UniverseConfig::getBranchLastSweptAt).orElse(null);
    }

    /**
     * 다음 정리까지 남은 분. 아직 한 번도 안 훑었거나({@code lastSweptAt} 이 {@code null}) 다음 정리 시각이 이미 지났으면
     * {@code null}. 재기동하면 주기가 다시 시작하므로 어림이다.
     */
    public Long minutesUntilNextSweep(LocalDateTime lastSweptAt) {
        return minutesUntilNextSweep(lastSweptAt, LocalDateTime.now());
    }

    Long minutesUntilNextSweep(LocalDateTime lastSweptAt, LocalDateTime now) {
        if (lastSweptAt == null) {
            return null;
        }
        // 서버 시계로 잰다 — 화면이 시각을 받아 제 시계로 빼면 시간대가 다를 때 어긋난다.
        long minutes = Duration.between(now, lastSweptAt.plus(Duration.ofMillis(intervalMs))).toMinutes();
        return minutes >= 0 ? minutes : null;
    }

    /** 지금 {@code idleDays} 로 훑으면 닫힐 branch — 오래 방치된 것부터. 저장 전에 영향을 보이는 자리라 아무것도 바꾸지 않는다. */
    @Transactional(readOnly = true)
    public List<LayerVersion> preview(Long universeId, int idleDays) {
        if (idleDays < 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "방치 일수는 1 이상이어야 합니다.");
        }
        List<LayerVersion> idle = new ArrayList<>(versionRepository.findIdleActiveBranches(
                universeId, MAIN_BRANCH_NAME, LocalDateTime.now().minusDays(idleDays)));
        idle.sort(Comparator.comparing(LayerVersion::lastActivityAt,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        return idle;
    }

    /** 규칙을 쓴다. {@code null} 은 규칙을 내린다. */
    @Transactional
    public void save(Long universeId, Integer idleDays) {
        if (universeId == null || !universeRepository.existsById(universeId)) {
            throw UniverseService.notFound(universeId);
        }
        if (idleDays != null && idleDays < 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "방치 일수는 1 이상이어야 합니다.");
        }
        universeConfigRepository.editRow(universeId, row -> {
            row.setBranchAutoCloseDays(idleDays);
            if (idleDays == null) {
                // 규칙을 내리면 "마지막 정리" 도 함께 내린다 — 다시 켠 규칙이 옛 시각을 제 것으로 보이지 않게.
                row.setBranchLastSweptAt(null);
            }
        });
    }

    /** 규칙이 있는 모든 범위를 한 번 훑는다. 닫은 branch 수를 돌려준다. */
    public int sweepAll() {
        return sweepAll(LocalDateTime.now());
    }

    int sweepAll(LocalDateTime now) {
        int closed = 0;
        for (UniverseConfig rule : universeConfigRepository.findByBranchAutoCloseDaysIsNotNull()) {
            Long universeId = rule.getUniverseId();
            Integer idleDays = rule.getBranchAutoCloseDays();
            if (idleDays < 1) {
                continue;
            }
            try {
                closed += sweep(universeId, idleDays, now);
                // 화면이 "마지막 정리" 를 보인다 — 범위마다 따로 남겨야 규칙을 나중에 쓴 범위도 제 시각을 갖는다.
                transaction.executeWithoutResult(status ->
                        universeConfigRepository.editRow(universeId, row -> row.setBranchLastSweptAt(now)));
            } catch (RuntimeException e) {
                // 한 범위의 실패가 다른 범위의 정리를 막지 않는다 — 다음 주기에 다시 본다.
                log.warn("방치 branch 정리 실패(universeId={})", universeId, e);
            }
        }
        return closed;
    }

    int sweep(Long universeId, int idleDays, LocalDateTime now) {
        Universe universe = universeRepository.findById(universeId).orElse(null);
        if (universe == null || universe.isDeleting()) {
            return 0;
        }
        LocalDateTime cutoff = now.minusDays(idleDays);
        List<LayerVersion> idle = versionRepository.findIdleActiveBranches(universeId, MAIN_BRANCH_NAME, cutoff);
        int closed = 0;
        for (LayerVersion branch : idle) {
            Integer changed = transaction.execute(status ->
                    versionRepository.closeIfIdle(branch.getVersionId(), MAIN_BRANCH_NAME, cutoff, now,
                            AuditLogService.ACTOR_BRANCH_AUTO_CLOSE, idleDays));
            if (changed == null || changed == 0) {
                continue;
            }
            closed++;
            auditLogService.recordAs(AuditLogService.ACTOR_BRANCH_AUTO_CLOSE, AuditLogService.ACTION_BRANCH_CLOSE,
                    "Branch " + branch.getBranchName(), true, "방치 " + idleDays + "일 규칙",
                    "universeId=" + universeId + " versionId=" + branch.getVersionId()
                            + " lastActivityAt=" + branch.lastActivityAt());
        }
        if (closed > 0) {
            log.info("방치 branch {}개를 닫았습니다 (universeId={}, idleDays={})", closed, universeId, idleDays);
        }
        return closed;
    }
}
