package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Semantic Layer Drift Watch — Universe 하나를 한 바퀴 읽어 표시를 잇고, 화면에 줄 것을 짓고, 설정을 쓴다.
 * 표시만 한다: Semantic Layer 의 어느 행도 쓰지 않는다.
 *
 * <p>사라짐은 두 번 연속 봐야 열린다 — 한 번 본 것은 PENDING 으로 남아 목록에 안 나온다. 판정하지 못한 DB Source·자리의
 * 표시는 있던 그대로 둔다(실패한 읽기를 "다 풀림" 으로 읽지 않는다).
 */
@Slf4j
@Service
public class DriftWatchService {

    /** 풀린 표시를 이만큼 보인 뒤 거둔다 — "해소됨" 거르기가 끝없이 자라지 않게. */
    static final int RESOLVED_KEEP_DAYS = 30;

    private final DriftWatchStore store;
    private final DriftDetector detector;
    private final SlVersionQueryService versionQueryService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper sourceCommentHelper;
    private final UniverseSourceViewService sourceViewService;
    private final UniverseRepository universeRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final long intervalMs;

    public DriftWatchService(DriftWatchStore store, DriftDetector detector, SlVersionQueryService versionQueryService,
                             SemanticTableRepository tableRepository, SemanticColumnRepository columnRepository,
                             ColumnDescriptionHelper columnDescriptionHelper, TableSourceCommentHelper sourceCommentHelper,
                             UniverseSourceViewService sourceViewService, UniverseRepository universeRepository,
                             ApplicationEventPublisher eventPublisher,
                             @Value("${quvi.sl.drift-watch.interval-ms:86400000}") long intervalMs) {
        this.store = store;
        this.detector = detector;
        this.versionQueryService = versionQueryService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.columnDescriptionHelper = columnDescriptionHelper;
        this.sourceCommentHelper = sourceCommentHelper;
        this.sourceViewService = sourceViewService;
        this.universeRepository = universeRepository;
        this.eventPublisher = eventPublisher;
        this.intervalMs = intervalMs;
    }

    // ── 감지 ────────────────────────────────────────────────────────────────

    /**
     * 한 바퀴. 고객 DB 를 읽으므로 DB 트랜잭션 밖에서 돈다 — 저장소 읽기·쓰기는 각자 짧게 끝난다. 꺼진 Universe 는 아무것도 안
     * 한다. 호출부가 lease 를 쥐고 부른다({@link DriftWatchRunner}).
     */
    public void scan(Long universeId) {
        scan(universeId, LocalDateTime.now());
    }

    void scan(Long universeId, LocalDateTime now) {
        DriftWatchSettings settings = store.settings(universeId);
        if (!settings.enabled()) return;
        DriftWatchState prev = store.stateToRewrite(universeId);
        List<UniverseSourceDto> sources = sourceViewService.dbSourcesOf(universeId);
        Optional<LayerVersion> main = versionQueryService.findMainVersion(universeId);

        DriftWatchState next = new DriftWatchState();
        next.setLastRunAt(now);
        next.getReads().putAll(prev.getReads());
        if (main.isEmpty()) {
            next.setFlags(new ArrayList<>(prev.getFlags()));
            saveStateIfWritable(universeId, next);
            return;
        }
        Long versionId = main.get().getVersionId();
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<SemanticColumn> columns = columnRepository.findByVersionIdOrderByNameAsc(versionId);
        columnDescriptionHelper.populate(columns);
        Map<Long, List<SemanticColumn>> columnsByTable = columns.stream()
                .collect(Collectors.groupingBy(SemanticColumn::getTableId));

        Map<String, DriftFlag> prevByKey = new LinkedHashMap<>();
        prev.getFlags().forEach(f -> prevByKey.put(f.getKey(), f));
        Set<Long> bound = new HashSet<>();
        Set<Long> judged = new HashSet<>();
        Map<String, Set<DriftKind>> held = new HashMap<>();
        Map<String, DriftFlag> nextByKey = new LinkedHashMap<>();

        for (UniverseSourceDto source : sources) {
            Long usid = source.getUniverseSourceId();
            bound.add(usid);
            if (!settings.reads(usid)) continue;
            List<SemanticTable> ofSource = tables.stream().filter(m -> usid.equals(m.getUniverseSourceId())).toList();
            DriftDetector.Observation obs = detector.observe(source, ofSource, columnsByTable,
                    m -> sourceCommentHelper.read(versionId, m.getTableId()), now);
            next.getReads().put(usid, obs.read());
            if (!obs.judged()) continue;
            judged.add(usid);
            held.putAll(obs.held());
            for (DriftFlag seen : obs.observed()) {
                nextByKey.put(seen.getKey(), carry(prevByKey.get(seen.getKey()), seen, now));
            }
        }
        next.getReads().keySet().retainAll(bound);

        for (DriftFlag p : prevByKey.values()) {
            if (nextByKey.containsKey(p.getKey()) || !bound.contains(p.getUniverseSourceId())) continue;
            boolean kept = !judged.contains(p.getUniverseSourceId())
                    || held.getOrDefault(DriftDetector.scopeOf(p.getUniverseSourceId(), p.getSchemaName(), p.getTableName()),
                    Set.of()).contains(p.getKind());
            if (kept) {
                nextByKey.put(p.getKey(), p);
            } else if (p.getStatus() == DriftStatus.OPEN) {
                p.setStatus(DriftStatus.RESOLVED);
                p.setResolvedAt(now);
                nextByKey.put(p.getKey(), p);
            } else if (p.getStatus() == DriftStatus.RESOLVED && p.getResolvedAt() != null
                    && p.getResolvedAt().isAfter(now.minusDays(RESOLVED_KEEP_DAYS))) {
                nextByKey.put(p.getKey(), p);
            }
            // PENDING 이 다음 읽기에서 안 보였으면 그냥 거둔다 — 열린 적 없는 표시다.
        }
        next.setFlags(new ArrayList<>(nextByKey.values()));
        saveStateIfWritable(universeId, next);
    }

    // 바퀴를 고를 때 걸렀어도 쓰기 직전에 다시 본다 — 고객 DB 를 읽는 사이 해체가 시작되면, 그 뒤에 쓴 행은 이미 지난 단계에
    // 남아 재실행이 끝나도 지워지지 않는다.
    private void saveStateIfWritable(Long universeId, DriftWatchState next) {
        if (universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            log.info("[sl-drift] 해체 중이거나 사라진 Universe — 감지 결과를 쓰지 않는다 (universeId={})", universeId);
            return;
        }
        store.saveState(universeId, next);
    }

    // ── 재판정 ────────────────────────────────────────────────────────────────

    /**
     * 고른 main Semantic Table 의 표시만 다시 판정한다 — 닫기만 한다: 이 읽기가 보지 못한 표시를 푼다(열린 것은 RESOLVED, 한 번 본
     * 것은 거둔다). 새 표시를 세우지도, 연속 수를 올리지도, 마지막 읽기를 바꾸지도 않는다 — 사라짐을 여는 것은 주기의 두 번 연속
     * 읽기다. 풀리지 않은 표시가 걸린 Semantic Table 이 없으면 {@code catalog} 를 읽지 않는다. 호출부가 lease 를 쥐고 부른다.
     */
    public void rejudge(Long universeId, Long universeSourceId, Predicate<SemanticTable> which,
                        Function<UniverseSourceDto, DriftDetector.Catalog> catalog) {
        rejudge(universeId, universeSourceId, which, catalog, LocalDateTime.now());
    }

    void rejudge(Long universeId, Long universeSourceId, Predicate<SemanticTable> which,
                 Function<UniverseSourceDto, DriftDetector.Catalog> catalog, LocalDateTime now) {
        if (!store.settings(universeId).reads(universeSourceId)) return;
        Optional<UniverseSourceDto> source = sourceViewService.dbSourcesOf(universeId).stream()
                .filter(s -> universeSourceId.equals(s.getUniverseSourceId())).findFirst();
        Optional<LayerVersion> main = versionQueryService.findMainVersion(universeId);
        if (source.isEmpty() || main.isEmpty()) return;
        Set<String> flagged = unresolvedScopes(universeId);
        Long versionId = main.get().getVersionId();
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(m -> universeSourceId.equals(m.getUniverseSourceId()))
                .filter(m -> flagged.contains(DriftDetector.scopeOf(universeSourceId, m.getSchemaName(), m.getTableName())))
                .filter(which)
                .toList();
        if (tables.isEmpty()) return;
        Set<Long> tableIds = tables.stream().map(SemanticTable::getTableId).collect(Collectors.toSet());
        Map<Long, List<SemanticColumn>> columnsByTable = columnRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(c -> tableIds.contains(c.getTableId()))
                .collect(Collectors.groupingBy(SemanticColumn::getTableId));

        DriftDetector.Observation obs = detector.observe(source.get(), catalog.apply(source.get()), tables, columnsByTable,
                m -> sourceCommentHelper.read(versionId, m.getTableId()), now);
        if (!obs.judged()) return;
        Set<String> judged = tables.stream()
                .map(m -> DriftDetector.scopeOf(universeSourceId, m.getSchemaName(), m.getTableName()))
                .collect(Collectors.toSet());
        Set<String> seen = obs.observed().stream().map(DriftFlag::getKey).collect(Collectors.toSet());
        // 고객 DB 를 다 읽은 뒤에 읽는다 — 그 사이 다른 바퀴가 쓴 것을 덮지 않게.
        closeFlags(universeId, now, p -> universeSourceId.equals(p.getUniverseSourceId())
                && judged.contains(scopeOfFlag(p))
                && !seen.contains(p.getKey())
                && !obs.held().getOrDefault(scopeOfFlag(p), Set.of()).contains(p.getKind()));
    }

    /** main 에 더는 Semantic Table 이 없는 자리의 표시를 푼다 — 가리키는 정의가 없으니 읽을 것이 없다. */
    public void resolveWithoutDefinition(Long universeId, Set<String> scopes) {
        if (scopes.isEmpty() || !store.settings(universeId).enabled()) return;
        closeFlags(universeId, LocalDateTime.now(), p -> scopes.contains(scopeOfFlag(p)));
    }

    /** 풀리지 않은(열린·한 번 본) 표시가 걸린 자리. */
    public Set<String> unresolvedScopes(Long universeId) {
        return store.state(universeId).getFlags().stream()
                .filter(f -> f.getStatus() != DriftStatus.RESOLVED)
                .map(DriftWatchService::scopeOfFlag)
                .collect(Collectors.toSet());
    }

    private void closeFlags(Long universeId, LocalDateTime now, Predicate<DriftFlag> closes) {
        DriftWatchState state = store.stateToRewrite(universeId);
        boolean changed = false;
        List<DriftFlag> kept = new ArrayList<>();
        for (DriftFlag p : state.getFlags()) {
            if (p.getStatus() == DriftStatus.RESOLVED || !closes.test(p)) {
                kept.add(p);
                continue;
            }
            changed = true;
            // 한 번 본 사라짐은 열린 적이 없다 — 주기 바퀴처럼 그냥 거둔다.
            if (p.getStatus() == DriftStatus.OPEN) {
                p.setStatus(DriftStatus.RESOLVED);
                p.setResolvedAt(now);
                kept.add(p);
            }
        }
        if (!changed) return;
        state.setFlags(kept);
        saveStateIfWritable(universeId, state);
    }

    static String scopeOfFlag(DriftFlag f) {
        return DriftDetector.scopeOf(f.getUniverseSourceId(), f.getSchemaName(), f.getTableName());
    }

    /** 앞 표시를 이어 붙인다. 풀린 표시가 다시 서면 새 표시다(처음 본 때·연속 수가 새로 선다). */
    static DriftFlag carry(DriftFlag prev, DriftFlag seen, LocalDateTime now) {
        boolean continues = prev != null && prev.getStatus() != DriftStatus.RESOLVED;
        seen.setStreak(continues ? prev.getStreak() + 1 : 1);
        seen.setFirstSeenAt(continues ? prev.getFirstSeenAt() : now);
        seen.setLastSeenAt(now);
        seen.setResolvedAt(null);
        seen.setStatus(seen.getKind().needsSecondRead() && seen.getStreak() < 2 ? DriftStatus.PENDING : DriftStatus.OPEN);
        return seen;
    }

    // ── 화면 ────────────────────────────────────────────────────────────────

    public long intervalMs() {
        return intervalMs;
    }

    /** Drift 탭이 그리는 것. 사람에게 보이는 상태는 OPEN·RESOLVED 둘이다 — PENDING 은 빠진다. */
    public Map<String, Object> view(Long universeId) {
        DriftWatchSettings settings = store.settings(universeId);
        DriftWatchState state = store.state(universeId);
        Map<Long, List<String>> schemas = schemasBySource(universeId);
        // 스위치를 켠 뒤 아직 한 바퀴도 돌지 않았으면 켠 DB Source 는 지금 읽힐 차례다 — DriftWatchRunner#due 와 같은 잣대라,
        // 켠 직후의 읽기가 lease 를 못 잡아 다음 tick 으로 밀려도 그 바퀴가 끝날 때까지 읽는 중이다.
        boolean firstReadDue = settings.turnedOnAt() != null
                && (state.getLastRunAt() == null || state.getLastRunAt().isBefore(settings.turnedOnAt()));

        List<Map<String, Object>> sources = new ArrayList<>();
        for (UniverseSourceDto s : sourceViewService.dbSourcesOf(universeId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("universeSourceId", s.getUniverseSourceId());
            row.put("label", s.getLabel());
            row.put("enabled", !settings.disabledSources().contains(s.getUniverseSourceId()));
            row.put("schemas", schemas.getOrDefault(s.getUniverseSourceId(), List.of()));
            row.put("lastRead", state.getReads().get(s.getUniverseSourceId()));
            row.put("reading", firstReadDue && settings.reads(s.getUniverseSourceId()));
            sources.add(row);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        int open = 0;
        for (DriftFlag f : state.getFlags()) {
            if (f.getStatus() == DriftStatus.PENDING) continue;
            if (f.getStatus() == DriftStatus.OPEN) open++;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", f.getKey());
            item.put("kind", f.getKind());
            item.put("universeSourceId", f.getUniverseSourceId());
            item.put("schemaName", f.getSchemaName());
            item.put("tableName", f.getTableName());
            item.put("column", f.getColumn());
            item.put("semanticTableName", f.getSemanticTableName());
            item.put("semanticColumnName", f.getSemanticColumnName());
            item.put("firstSeenAt", f.getFirstSeenAt());
            item.put("lastSeenAt", f.getLastSeenAt());
            item.put("resolvedAt", f.getResolvedAt());
            item.put("streak", f.getStreak());
            item.put("status", f.getStatus().name());
            item.put("recordedComment", f.getRecordedComment());
            item.put("currentComment", f.getCurrentComment());
            item.put("description", f.getDescription());
            items.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", settings.enabled());
        out.put("periodHours", Math.max(1, Math.round(intervalMs / 3_600_000.0)));
        out.put("lastRunAt", state.getLastRunAt());
        out.put("sources", sources);
        out.put("items", items);
        out.put("openCount", open);
        return out;
    }

    /** DB Source 마다 main 의 Semantic Table 이 가리키는 schema — 켬/끔 줄에 "무엇을 읽는가" 로 보인다. */
    private Map<Long, List<String>> schemasBySource(Long universeId) {
        Map<Long, List<String>> out = new HashMap<>();
        versionQueryService.findMainVersion(universeId).ifPresent(v -> {
            for (SemanticTable m : tableRepository.findByVersionIdOrderByNameAsc(v.getVersionId())) {
                if (m.getUniverseSourceId() == null || m.getSchemaName() == null || m.getSchemaName().isBlank()) continue;
                List<String> list = out.computeIfAbsent(m.getUniverseSourceId(), k -> new ArrayList<>());
                if (!list.contains(m.getSchemaName())) list.add(m.getSchemaName());
            }
        });
        return out;
    }

    // ── 사람의 쓰기 ──────────────────────────────────────────────────────────

    /** 스위치가 켜졌으면(Universe 를 켬, 뺀 DB Source 를 다시 넣음) 커밋 뒤 첫 읽기를 세운다 — 한 주기를 기다리지 않는다. */
    public void saveSettings(Long universeId, boolean enabled, Collection<Long> disabledSources) {
        Set<Long> bound = sourceViewService.dbSourcesOf(universeId).stream()
                .map(UniverseSourceDto::getUniverseSourceId).collect(Collectors.toSet());
        List<Long> disabled = disabledSources == null ? List.of()
                : disabledSources.stream().filter(bound::contains).distinct().sorted().toList();
        DriftWatchSettings before = store.settings(universeId);
        boolean turnedOn = enabled && (!before.enabled() || !disabled.containsAll(before.disabledSources()));
        store.saveSettings(universeId, new DriftWatchSettings(enabled, disabled,
                turnedOn ? LocalDateTime.now() : before.turnedOnAt()));
        if (turnedOn) eventPublisher.publishEvent(new DriftWatchTurnedOn(universeId));
    }
}
