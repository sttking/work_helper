package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Action;
import com.daquv.quvi.dto.suggestion.Suggestion.Kind;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.dto.suggestion.SuggestionBatchDto;
import com.daquv.quvi.dto.suggestion.SuggestionBatchesDto;
import com.daquv.quvi.dto.suggestion.SuggestionCountsDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto.SignalCount;
import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SignalPolarity;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.signal.SignalPolicy;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Stream;

/**
 * Suggestion 의 큐 — 목록과 판정. 판정은 운영자가 agent 로 한다: 그 호출을 Branch 에서 실행했으면
 * 반영함, 아니면 버림. 후보가 몇 번 겨눠졌든 사람 없이 닫히지 않는다.
 */
@Service
@RequiredArgsConstructor
public class SuggestionReviewService {

    /** 큐를 읽고 카드를 보는 역할 — 펼친 역할로 잰다. */
    public static final Set<QuviRole> READERS = QuviRole.CURATION_READERS;

    /** 반영·버림을 누르는 역할. Auditor 는 Suggestion 을 남기기만 한다. */
    public static final Set<QuviRole> JUDGES = QuviRole.CURATORS;


    public enum Sort { SAME_TARGET, RECENT }

    private final SuggestionStore store;
    private final SignalEventRepository signalEventRepository;
    private final SignalPolicy signalPolicy;

    /**
     * 정렬은 순서만 바꾼다 — 어느 정렬에서나 같은 집합이 나온다. 같은 자리 건수는 미판정 후보끼리 센 그때의
     * 파생값이고 후보에 적히지 않는다. 같은 자리 세기는 거름 조건과 무관하게 센다.
     */
    @Transactional(readOnly = true)
    public Page<SuggestionItemDto> list(Long universeId, Filter filter, Grouping grouping, Sort sort,
                                        int page, int size) {
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);
        Window rows = rows(universeId, filter, grouping, sort, PageBounds.offset(safePage, safeSize), safeSize);
        return new PageImpl<>(rows.items(), PageRequest.of(safePage, safeSize), rows.total());
    }

    /** 화면의 표와 고르는 줄에 보이는 개수 — 목록과 같은 조건(Batch 포함)으로 세되, 각 묶음은 제 차원의 조건만 뺀다. */
    @Transactional(readOnly = true)
    public SuggestionCountsDto counts(Long universeId, Filter filter, Grouping grouping) {
        Map<String, Integer> cells = new HashMap<>();
        Map<String, Integer> byStatus = new HashMap<>();
        Map<String, Integer> bySource = new HashMap<>();
        if (universeId != null) {
            List<Suggestion> all = store.listUniverse(universeId);
            Map<String, Integer> sizes = batchSizes(all);
            Filter anyStatus = filter.withoutStatus();
            Filter anySource = filter.withoutSource();
            Filter anyKind = filter.withoutKindAndAction();
            for (Suggestion c : all) {
                if (!grouping.admits(c, sizes)) continue;
                if (anyStatus.admits(c)) byStatus.merge(c.status().name(), 1, Integer::sum);
                if (anySource.admits(c)) bySource.merge(c.source().name(), 1, Integer::sum);
                if (anyKind.admits(c)) cells.merge(c.kind().name() + ":" + c.action().name(), 1, Integer::sum);
            }
        }
        return new SuggestionCountsDto(cells, byStatus, bySource);
    }

    /** {@code [offset, offset+limit)} 그대로 — 쪽 경계에 맞추지 않는다. */
    @Transactional(readOnly = true)
    public Window window(Long universeId, Status status, Sort sort, int offset, int limit) {
        return window(universeId, new Filter(status, null, null, null, null), Grouping.ANY, sort, offset, limit);
    }

    @Transactional(readOnly = true)
    public Window window(Long universeId, Filter filter, Grouping grouping, Sort sort, int offset, int limit) {
        return rows(universeId, filter, grouping, sort, Math.max(0, offset), Math.max(1, Math.min(limit, 100)));
    }

    public record Window(List<SuggestionItemDto> items, int total) {}

    /** 목록의 행과 같은 모양. 상태 조건 없이 찾는다 — 이 하나를 가리키는 주소(Issue 의 링크)는 판정된 것도 연다. */
    @Transactional(readOnly = true)
    public SuggestionItemDto item(Long universeId, String id) {
        String wanted = require(universeId, id).id();
        return rows(universeId, (c, sizes) -> wanted.equals(c.id()), Sort.RECENT, 0, 1).items().stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Suggestion 이 없습니다: " + id));
    }

    /**
     * Batch 보기의 한 쪽 — Batch 단위로 쪽을 나눈다. Batch 안의 행은 {@link #list} 의 {@code Grouping.batch} 로 따로 읽는다.
     * 개수는 목록과 같은 조건으로 센다.
     */
    @Transactional(readOnly = true)
    public SuggestionBatchesDto batches(Long universeId, Filter filter, int page, int size) {
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);
        BatchWindow window = batchWindow(universeId, filter, PageBounds.offset(safePage, safeSize), safeSize);
        return new SuggestionBatchesDto(new PageImpl<>(window.heads(), PageRequest.of(safePage, safeSize), window.total()),
                window.looseTotal());
    }

    /** Batch 머리의 {@code [offset, offset+limit)} 그대로 — 쪽 경계에 맞추지 않는다. */
    @Transactional(readOnly = true)
    public BatchWindow batchWindow(Long universeId, Filter filter, int offset, int limit) {
        if (universeId == null) {
            return new BatchWindow(List.of(), 0, 0);
        }
        List<Suggestion> all = store.listUniverse(universeId);
        Map<String, Integer> sizes = batchSizes(all);
        Map<String, List<Suggestion>> byBatch = new LinkedHashMap<>();
        int loose = 0;
        for (Suggestion c : all) {
            if (!filter.admits(c)) continue;
            if (isBatched(c, sizes)) {
                byBatch.computeIfAbsent(c.workflowId(), k -> new ArrayList<>()).add(c);
            } else {
                loose++;
            }
        }
        List<SuggestionBatchDto> heads = byBatch.entrySet().stream()
                .map(e -> head(e.getKey(), e.getValue()))
                .sorted(Comparator.comparing(SuggestionBatchDto::to, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(SuggestionBatchDto::id))
                .toList();
        int from = Math.min(Math.max(0, offset), heads.size());
        int to = Math.min(from + Math.max(1, Math.min(limit, 100)), heads.size());
        return new BatchWindow(heads.subList(from, to), heads.size(), loose);
    }

    public record BatchWindow(List<SuggestionBatchDto> heads, int total, int looseTotal) {}

    private static SuggestionBatchDto head(String id, List<Suggestion> members) {
        Map<String, Integer> actions = new LinkedHashMap<>();
        int applicable = 0;
        LocalDateTime first = null;
        LocalDateTime last = null;
        for (Suggestion c : members) {
            actions.merge(c.action().name(), 1, Integer::sum);
            if (c.status() == Status.PENDING && c.kind() == Kind.EVAL_CASE) applicable++;
            if (c.createdAt() != null) {
                if (first == null || c.createdAt().isBefore(first)) first = c.createdAt();
                if (last == null || c.createdAt().isAfter(last)) last = c.createdAt();
            }
        }
        return new SuggestionBatchDto(id, members.get(0).userId(), members.size(), actions, applicable, first, last);
    }

    /**
     * Batch = 한 MCP session 이 남긴 Suggestion 둘 이상. 상태·조건과 무관하게 session 이 남긴 전체로 센다 — 일부를
     * 반영해도 남은 것이 같은 Batch 에 있어야 한다. 답하는 agent·Prospector 의 workflowId 는 turn 하나라 Batch 가 되지 않는다.
     */
    private static Map<String, Integer> batchSizes(List<Suggestion> all) {
        Map<String, Integer> sizes = new HashMap<>();
        for (Suggestion c : all) {
            if (c.source() == Source.MCP && c.workflowId() != null) sizes.merge(c.workflowId(), 1, Integer::sum);
        }
        return sizes;
    }

    private static boolean isBatched(Suggestion c, Map<String, Integer> sizes) {
        return c.source() == Source.MCP && c.workflowId() != null && sizes.getOrDefault(c.workflowId(), 0) >= 2;
    }

    /**
     * 목록·Batch 보기·개수가 함께 쓰는 거름 조건 — 셋이 같은 정의로 걸러야 화면의 건수와 목록이 맞는다.
     * null 인 조건은 거르지 않는다. {@code query} 는 빈 값도 거르지 않고, 자리·사유·사용자의 말에서 대소문자 없이 찾는다.
     */
    public record Filter(Status status, Kind kind, Action action, Source source, String query) {

        boolean admits(Suggestion c) {
            return (status == null || c.status() == status)
                    && (kind == null || c.kind() == kind)
                    && (action == null || c.action() == action)
                    && (source == null || c.source() == source)
                    && matches(c, query);
        }

        Filter withoutStatus() {
            return new Filter(null, kind, action, source, query);
        }

        Filter withoutSource() {
            return new Filter(status, kind, action, null, query);
        }

        // 종류 × 동사 표의 칸은 두 차원을 함께 가지므로 둘을 같이 뺀다.
        Filter withoutKindAndAction() {
            return new Filter(status, null, null, source, query);
        }
    }

    /**
     * 목록을 Batch 로 좁힌다.
     *
     * @param batch     null 이 아니면 그 Batch 의 것만
     * @param looseOnly true 면 어느 Batch 에도 속하지 않은 것만. {@code batch} 가 있으면 무시한다
     */
    public record Grouping(String batch, boolean looseOnly) {
        public static final Grouping ANY = new Grouping(null, false);

        boolean admits(Suggestion c, Map<String, Integer> sizes) {
            if (batch != null && !batch.isBlank()) {
                return batch.equals(c.workflowId()) && isBatched(c, sizes);
            }
            return !looseOnly || !isBatched(c, sizes);
        }
    }

    private Window rows(Long universeId, Filter filter, Grouping grouping, Sort sort, int offset, int limit) {
        return rows(universeId, (c, sizes) -> filter.admits(c) && grouping.admits(c, sizes), sort, offset, limit);
    }

    // 행(DTO)은 [offset, offset+limit) 에 든 것만 만든다. 신호 무게는 같은 자리 정렬의 동점 가르기에만 들어,
    // 최근 순이면 신호도 그 쪽에 든 것만 읽는다.
    private Window rows(Long universeId, BiPredicate<Suggestion, Map<String, Integer>> admits, Sort sort, int offset,
                        int limit) {
        if (universeId == null) {
            return new Window(List.of(), 0);
        }
        List<Suggestion> all = store.listUniverse(universeId);
        Map<String, Integer> sizes = batchSizes(all);
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Set<String>> users = new HashMap<>();
        for (Suggestion c : all) {
            if (c.status() != Status.PENDING) continue;
            counts.merge(c.targetKey(), 1, Integer::sum);
            users.computeIfAbsent(c.targetKey(), k -> new HashSet<>()).add(Objects.toString(c.userId(), ""));
        }
        List<Suggestion> shown = all.stream()
                .filter(c -> admits.test(c, sizes))
                .toList();
        Map<String, List<SignalEvent>> weighed = sort == Sort.RECENT ? Map.of() : signalsOfEvalCases(shown);
        List<Row> sorted = shown.stream()
                .map(c -> new Row(c, counts.getOrDefault(c.targetKey(), 0),
                        users.getOrDefault(c.targetKey(), Set.of()).size(), signalWeight(signalsOf(c, weighed))))
                .sorted(comparator(sort))
                .toList();
        int from = Math.min(offset, sorted.size());
        int to = Math.min(from + limit, sorted.size());
        List<Row> slice = sorted.subList(from, to);
        Map<String, List<SignalEvent>> events = sort == Sort.RECENT
                ? signalsOfEvalCases(slice.stream().map(Row::suggestion).toList()) : weighed;
        List<SuggestionItemDto> items = slice.stream()
                .map(r -> {
                    Suggestion c = r.suggestion();
                    return SuggestionItemDto.of(c, r.sameTargetCount(), r.sameTargetUsers(),
                            countByKind(signalsOf(c, events)),
                            isBatched(c, sizes) ? c.workflowId() : null,
                            isBatched(c, sizes) ? sizes.get(c.workflowId()) : 0);
                })
                .toList();
        return new Window(items, sorted.size());
    }

    private static List<SignalEvent> signalsOf(Suggestion c, Map<String, List<SignalEvent>> events) {
        return newEvalCase(c) ? events.getOrDefault(c.workflowId(), List.of()) : List.of();
    }

    // 신호는 새 Eval Case 에만 선다 — 기존 케이스를 고치거나 지우자는 Suggestion 에서 신호는 그 turn 의 답에 붙은 것이다.
    private static boolean newEvalCase(Suggestion c) {
        return c.kind() == Kind.EVAL_CASE && c.action() == Action.ADD;
    }

    private static boolean matches(Suggestion c, String query) {
        if (query == null || query.isBlank()) return true;
        String q = query.trim().toLowerCase(Locale.ROOT);
        return Stream.of(c.place(), c.reason(), c.said())
                .anyMatch(text -> text != null && text.toLowerCase(Locale.ROOT).contains(q));
    }

    /** 정렬 키를 단 Suggestion — 신호 무게는 정렬에만 쓰고 행에 싣지 않는다. */
    record Row(Suggestion suggestion, int sameTargetCount, int sameTargetUsers, int signalWeight) {}

    private Map<String, List<SignalEvent>> signalsOfEvalCases(List<Suggestion> shown) {
        Set<String> workflowIds = new HashSet<>();
        for (Suggestion c : shown) {
            if (newEvalCase(c) && c.workflowId() != null) workflowIds.add(c.workflowId());
        }
        if (workflowIds.isEmpty()) return Map.of();
        Map<String, List<SignalEvent>> byWorkflow = new HashMap<>();
        for (SignalEvent e : InListChunks.query(workflowIds, signalEventRepository::findByWorkflowIdIn)) {
            byWorkflow.computeIfAbsent(e.getWorkflowId(), k -> new ArrayList<>()).add(e);
        }
        return byWorkflow;
    }

    private static List<SignalCount> countByKind(List<SignalEvent> events) {
        if (events.isEmpty()) return List.of();
        Map<SignalKind, Integer> counts = new EnumMap<>(SignalKind.class);
        for (SignalEvent e : events) counts.merge(e.getKind(), 1, Integer::sum);
        return counts.entrySet().stream().map(e -> new SignalCount(e.getKey(), e.getValue())).toList();
    }

    // 부호를 합산하지 않고 크기만 더한다 — 긍정이 부정을 지우면 "고쳐서 썼다" 가 "그대로 썼다" 에 묻힌다. 둘 다 그 답이
    // 실제로 쓰였다는 뜻이라 먼저 볼 근거다.
    private int signalWeight(List<SignalEvent> events) {
        if (events.isEmpty()) return 0;
        return signalPolicy.scoreOf(events, SignalPolarity.POSITIVE)
                + signalPolicy.scoreOf(events, SignalPolarity.NEGATIVE);
    }

    static Comparator<Row> comparator(Sort sort) {
        Comparator<Row> recent = Comparator
                .comparing((Row r) -> r.suggestion().createdAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(r -> r.suggestion().id());
        if (sort == Sort.RECENT) {
            return recent;
        }
        return Comparator.comparingInt(Row::sameTargetCount).reversed()
                .thenComparing(Comparator.comparingInt(Row::sameTargetUsers).reversed())
                .thenComparing(Comparator.comparingInt(Row::signalWeight).reversed())
                .thenComparing(recent);
    }

    /**
     * 후보 하나를 닫는다. 반영함은 운영자가 그 호출(또는 다듬은 호출)을 이미 Branch 에 실행했다는 판정이고, 이 메서드는
     * 아무것도 쓰지 않는다 — 쓰기는 agent 의 편집 도구가 했다.
     *
     * @param note   null·빈 값이면 사유 없이 버린다
     * @param branch 반영한 Branch 이름. 버릴 때는 null
     */
    @Transactional
    public Suggestion resolve(Long universeId, String id, Status to, String note, String actorId,
                                      String branch) {
        if (to == null || to == Status.PENDING) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "판정은 반영함이나 버림이다.");
        }
        store.lock();
        Suggestion c = requirePending(universeId, id);
        // 반영함은 반영 중 표시를 잡은 그 반영만 부른다. 버림이 그 사이에 끼면 편집은 Branch 에 남고 판정은 버림이 된다.
        if (to == Status.DISMISSED && store.isApplying(c)) {
            throw applying();
        }
        Suggestion resolved = c.resolved(to, actorId, LocalDateTime.now(),
                note == null || note.isBlank() ? null : note.trim(), to == Status.APPLIED ? branch : null);
        store.replace(resolved);
        store.clearApplying(c);
        return resolved;
    }

    /**
     * 반영을 시작한다 — 미판정이고 다른 반영이 잡고 있지 않으면 반영 중으로 표시하고 돌려준다. 편집을 쓰기 전에 불러, 두 번째
     * 누름은 아무것도 쓰기 전에 거절된다.
     *
     * <p>계약: 부른 쪽은 끝에 반드시 {@link #resolve} 하거나 {@link #release} 한다. 그러지 못하고 죽으면 표시는 lease 가 지나야 풀린다.
     * 편집이 이미 커밋됐는데 닫지 못했으면 release 하지 않는다 — 다시 누른 반영이 같은 편집을 또 쓴다.
     */
    @Transactional
    public Suggestion claim(Long universeId, String id) {
        store.lock();
        Suggestion c = requirePending(universeId, id);
        if (!store.tryMarkApplying(c)) {
            throw applying();
        }
        return c;
    }

    /** {@link #claim} 한 반영이 닫지 않고 끝났다 — 다시 판정할 수 있게 표시를 거둔다. */
    @Transactional
    public void release(Long universeId, String id) {
        store.lock();
        store.clearApplying(require(universeId, id));
    }

    private Suggestion requirePending(Long universeId, String id) {
        Suggestion c = require(universeId, id);
        if (c.status() != Status.PENDING) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 판정된 Suggestion 입니다.");
        }
        return c;
    }

    private static BusinessException applying() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "다른 사람이 이 Suggestion 을 반영하고 있습니다 — 끝난 뒤 다시 보세요.");
    }

    @Transactional(readOnly = true)
    public Suggestion require(Long universeId, String id) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        Key key = Key.parse(id);
        return store.find(universeId, key.workflowId(), key.source(), key.index())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Suggestion 이 없습니다: " + id));
    }

    /** 후보 번호 {@code workflowId:SOURCE:index} — workflowId 안에 ':' 가 있어도 뒤에서부터 끊는다. */
    record Key(String workflowId, Source source, int index) {
        static Key parse(String id) {
            if (id != null) {
                int last = id.lastIndexOf(':');
                int mid = last > 0 ? id.lastIndexOf(':', last - 1) : -1;
                if (mid > 0) {
                    try {
                        return new Key(id.substring(0, mid), Source.valueOf(id.substring(mid + 1, last)),
                                Integer.parseInt(id.substring(last + 1)));
                    } catch (IllegalArgumentException e) {
                        // 아래 오류로 떨어진다
                    }
                }
            }
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "모르는 Suggestion 번호: " + id);
        }
    }
}
