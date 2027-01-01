package com.daquv.quvi.service.columnprofile;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Target;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CollectionSchedule;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Column Profile 수집 pass — 각 Universe 의 active main 에서 켜진 column 규칙이 요구하는 profile 을 예약대로 모으고, active
 * main 과 살아 있는 branch 의 어느 규칙도(켜짐과 상관없이) 지목하지 않는 profile 은 마지막 수집에서 하루가 지나면 지운다.
 *
 * <p>계약: <b>지우기와 예약 수집은 다른 규칙 집합을 본다.</b> branch 규칙이나 꺼진 규칙만 지목하는 profile 은 남지만 사람이
 * 눌러야만 모인다 — branch 마다 예약이 돌면 같은 column 을 branch 수만큼 읽는다. 시점과 회차 잡기는 Code Mapping 자동 수집과
 * 같다 — 다음 회차는 마지막 수집(사람이 누른 것 포함) 뒤의 첫 예약 시점이고, 회차는 profile 행의 마지막 수집 시각을 조건부
 * UPDATE 로 옮겨 잡아 여러 instance 중 한 곳만 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ColumnProfileAutoCollector implements WorkHeldHere {

    // 쓸 수 있거나 PR 로 얼어 있는 branch. 닫히거나 merge 된 branch, run 의 설정 스냅샷(SNAPSHOT)은 profile 을 붙잡지 않는다.
    private static final List<LayerVersionStatus> LIVE_BRANCH_STATUSES =
            List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    // 잦음은 고정 기준 시각부터 FREQUENCY_SAMPLE 번째 회차가 얼마나 일찍 오는지로 잰다 — 기준을 now 로 두면 요일·날짜가 낀
    // cron 끼리의 승패가 tick 마다 바뀐다.
    private static final LocalDateTime FREQUENCY_ANCHOR = LocalDateTime.of(2000, 1, 1, 0, 0);
    private static final int FREQUENCY_SAMPLE = 64;

    // 규칙을 저장하기 전에 값을 보려고 모은 profile 은 아직 아무 규칙도 지목하지 않는다 — 다음 tick 에 지우면 저장할 때쯤 사라져
    // 있다. 마지막 수집에서 이만큼 지나기 전에는 지목이 없어도 남긴다.
    static final Duration UNNAMED_GRACE = Duration.ofDays(1);

    private final UniverseRepository universeRepository;
    private final SlVersionService slVersionService;
    private final LayerVersionRepository versionRepository;
    private final ColumnProfileTargets targets;
    private final ColumnProfileRepository profileRepository;
    private final ColumnProfileStore store;
    private final ColumnProfileCollectionService collectionService;

    // 수집 하나가 tick 간격보다 길 수 있고 고객 DB 를 쓰므로, 공유 스케줄러 풀 밖 자기 스레드에서 돈다.
    private final OwnThreadTick thread = new OwnThreadTick("column-profile-auto-collect");

    @Scheduled(fixedDelayString = "${quvi.column-profile.auto-collect.tick-interval-ms:60000}",
            initialDelayString = "${quvi.column-profile.auto-collect.initial-delay-ms:60000}")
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
            if (universe.isDeleting()) continue;
            // 한 곳의 예외가 tick 을 빠져나가면 findAll 순서가 같아 매 tick 같은 자리에서 끊기고 뒤쪽은 계속 굶는다.
            try {
                ran += runUniverse(universe.getUniverseId(), now);
            } catch (RuntimeException e) {
                log.warn("[column-profile-auto-collect] Universe 처리 실패 universeId={}: {}",
                        universe.getUniverseId(), e.getMessage());
            }
        }
        return ran;
    }

    private int runUniverse(Long universeId, LocalDateTime now) {
        // main 이 없으면 무엇이 요구되는지 알 수 없다 — 지우지도 모으지도 않는다.
        Optional<LayerVersion> main = slVersionService.findMainVersionForUniverse(universeId);
        if (main.isEmpty()) return 0;
        List<Target> onMain = targets.forVersion(main.get().getVersionId());
        // 남길 키를 다 읽은 뒤에 지운다 — branch 를 읽다 실패하면 Universe 가 통째로 건너뛰어져 아무것도 지우지 않는다.
        dropUnnamed(universeId, namedKeys(universeId, onMain), now);

        Map<String, List<Target>> required = requiredByProfile(onMain);

        Map<Long, String> schedules = targets.schedulesOf(
                required.values().stream().flatMap(List::stream).map(t -> t.rule().getId()).toList());
        int ran = 0;
        for (Map.Entry<String, List<Target>> group : required.entrySet()) {
            if (!writable(universeId)) return ran;
            try {
                if (runIfDue(universeId, group.getKey(), group.getValue(), schedules, now)) ran++;
            } catch (RuntimeException e) {
                log.warn("[column-profile-auto-collect] profile 처리 실패 universeId={}, ruleId={}: {}",
                        universeId, group.getValue().get(0).rule().getId(), e.getMessage());
            }
        }
        return ran;
    }

    // 바퀴가 도는 사이 해체가 시작될 수 있다 — 표시가 서면 남은 profile 은 고객 DB 를 읽지 않는다.
    private boolean writable(Long universeId) {
        return universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isPresent();
    }

    /** profile 키 → 그 profile 을 요구하는 main 의 켜진 규칙들. Operator 가 빈 규칙은 profile 이 있을 수 없어 빠진다. */
    private Map<String, List<Target>> requiredByProfile(List<Target> onMain) {
        Map<String, List<Target>> byKey = new LinkedHashMap<>();
        for (Target target : onMain) {
            String key = target.profileKey();
            if (key == null || !target.rule().isEnabled()) continue;
            byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(target);
        }
        return byKey;
    }

    /** active main 과 살아 있는 branch 의 규칙이 켜짐과 상관없이 지목하는 profile 키 전부. */
    private Set<String> namedKeys(Long universeId, List<Target> onMain) {
        Set<String> named = new HashSet<>();
        addKeys(named, onMain);
        for (LayerVersion branch : versionRepository.findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(
                universeId, LayerVersion.MAIN_BRANCH_NAME, LIVE_BRANCH_STATUSES)) {
            addKeys(named, targets.forVersion(branch.getVersionId()));
        }
        return named;
    }

    private static void addKeys(Set<String> into, List<Target> found) {
        for (Target target : found) {
            String key = target.profileKey();
            if (key != null) into.add(key);
        }
    }

    private void dropUnnamed(Long universeId, Set<String> named, LocalDateTime now) {
        LocalDateTime graceStart = now.minus(UNNAMED_GRACE);
        for (ColumnProfile profile : profileRepository.findByUniverseId(universeId)) {
            if (named.contains(profile.getProfileKey())) continue;
            LocalDateTime touched = profile.getLastCollectedAt() != null ? profile.getLastCollectedAt() : profile.getCreatedAt();
            if (touched != null && touched.isAfter(graceStart)) continue;
            try {
                store.drop(profile.getId());
                log.info("[column-profile-auto-collect] 지목하는 규칙이 없어 지움 universeId={}, profileId={}",
                        universeId, profile.getId());
            } catch (RuntimeException e) {
                log.warn("[column-profile-auto-collect] 지우기 실패 profileId={}: {}", profile.getId(), e.getMessage());
            }
        }
    }

    /** @return manual·읽을 수 없는 schedule 뿐이면 null */
    private static Target mostFrequent(List<Target> group, Map<Long, String> schedules) {
        Target best = null;
        LocalDateTime bestEnd = null;
        for (Target target : group) {
            LocalDateTime end = sampleEnd(schedules.get(target.rule().getId()));
            if (end == null) continue;
            // 같으면 rule id 가 작은 쪽 — group 순서에 기대면 tick 마다 이기는 규칙이 바뀌어 회차가 흔들린다.
            if (best == null || end.isBefore(bestEnd)
                    || (end.isEqual(bestEnd) && target.rule().getId() < best.rule().getId())) {
                best = target;
                bestEnd = end;
            }
        }
        return best;
    }

    private static LocalDateTime sampleEnd(String schedule) {
        LocalDateTime at = FREQUENCY_ANCHOR;
        for (int i = 0; i < FREQUENCY_SAMPLE && at != null; i++) {
            at = CollectionSchedule.nextAfter(schedule, at, at);
        }
        return at;
    }

    private boolean runIfDue(Long universeId, String profileKey, List<Target> group, Map<Long, String> schedules,
            LocalDateTime now) {
        Optional<ColumnProfile> existing = profileRepository.findByUniverseIdAndProfileKey(universeId, profileKey);
        LocalDateTime seen = existing.map(ColumnProfile::getLastCollectedAt).orElse(null);

        // 여러 규칙이 요구하면 가장 잦은 schedule 하나만 따른다 — 규칙마다 다음 회차가 먼저 오는 쪽을 따르면 시각이 다른
        // 매일 두 schedule 이 하루 두 번 돌아, 공유 profile 이 규칙 수만큼 돈다.
        Target chosen = mostFrequent(group, schedules);
        if (chosen == null) return false;
        LocalDateTime due = CollectionSchedule.nextAfter(schedules.get(chosen.rule().getId()), seen, now);
        if (due == null || due.isAfter(now)) return false;

        // 행은 회차가 왔을 때만 만든다 — manual 뿐인 column 에 빈 profile 을 깔지 않는다.
        Long profileId = existing.map(ColumnProfile::getId)
                .orElseGet(() -> store.ensure(universeId, chosen.location(), chosen.operatorUserId()).getId());
        int claimed = seen == null
                ? profileRepository.claimFirst(profileId, now)
                : profileRepository.claimAfter(profileId, seen, now);
        if (claimed != 1) return false;

        // 실패는 수집이 profile 의 상태와 사유로 남긴다. 다음 회차는 예약대로 다시 돈다.
        try {
            collectionService.collect(chosen.rule().getId());
        } catch (Exception e) {
            log.warn("[column-profile-auto-collect] 수집 실패 ruleId={}: {}", chosen.rule().getId(), e.getMessage());
        }
        return true;
    }
}
