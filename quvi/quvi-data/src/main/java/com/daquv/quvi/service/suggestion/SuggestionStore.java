package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.SuggestionTurn;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Suggestion 의 저장소. 한 turn 의 한 출처가 후보 목록 하나다.
 *
 * <p>목록 본문은 한없이 자라 text_store 에 두고, Universe 의 큐가 어느 turn 의 목록인지는 {@link SuggestionTurn} 행으로 찾는다 —
 * text_store 를 Universe 접두로 훑지 않는다. 반영 중 표시는 승패를 한 문장이 정해야 하므로 {@link LeaseService} 의 lease 다.
 *
 * <p>목록마다 미판정 것만 담은 짝 필드({@code <출처>_OPEN})를 같은 entity 에 함께 쓴다 — 미판정만 묻는 호출이 판정 끝난
 * 이력을 읽고 풀지 않게. 짝 필드가 하나라도 있는 entity 는 목록마다 짝을 갖는다.
 *
 * <p>목록 쓰기는 {@link #lock} 아래에서만 한다 — 목록 하나를 통째로 다시 쓰므로, 같은 turn 의 카드 여럿을 여러 사람이 함께
 * 판정하면 늦게 쓴 쪽이 앞의 판정을 미판정으로 되돌린다.
 *
 * <p>목록을 쓸 때마다 Universe 설정 행의 도장({@link UniverseConfig#getSuggestionQueueStamp})을 새로 찍는다. 큐 전체 읽기는
 * 도장이 같으면 이 instance 가 풀어 둔 것을 돌려준다 — 다른 instance 가 쓴 것도 도장이 바뀌어 다시 읽힌다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SuggestionStore {

    private static final TypeReference<List<Suggestion>> LIST_TYPE = new TypeReference<>() {};
    private static final List<String> FIELDS = Arrays.stream(Suggestion.Source.values())
            .map(Enum::name).toList();
    private static final String OPEN_SUFFIX = "_OPEN";
    private static final List<String> OPEN_FIELDS = FIELDS.stream().map(f -> f + OPEN_SUFFIX).toList();
    private static final String APPLYING_KEY_PREFIX = "suggestion-applying:";
    // 반영하던 instance 가 죽으면 표시가 남는다 — 이만큼 지나면 버려진 것으로 보고 다시 반영하게 둔다. 편집 도구와 Gold SQL
    // 확인 실행이 끝나기에 넉넉해야 한다: 짧으면 아직 도는 반영 옆에서 두 번째 반영이 시작된다.
    static final Duration APPLYING_LEASE = Duration.ofMinutes(10);
    // 화면을 여는 Universe 수만큼만 있으면 된다 — 넘치면 아무거나 하나 버린다.
    private static final int MAX_CACHED_UNIVERSES = 32;

    private record Cached(String stamp, List<Suggestion> queue) {}

    private final TextStoreService textStoreService;
    private final SuggestionTurnRepository turnRepository;
    private final UniverseConfigRepository universeConfigRepository;
    private final ObjectMapper objectMapper;
    private final NamedLock namedLock;
    private final LeaseService leaseService;
    private final Map<Long, Cached> queues = new ConcurrentHashMap<>();

    static String entityId(Long universeId, String workflowId) {
        return universeId + ":" + workflowId;
    }

    private List<String> entityIdsOf(Long universeId) {
        return turnRepository.workflowIdsOf(universeId).stream().map(w -> entityId(universeId, w)).toList();
    }

    /** 그 turn 의 그 출처 목록 끝에 후보 하나를 붙이고, 붙은 번호로 고친 후보를 돌려준다. */
    @Transactional
    public Suggestion append(Suggestion candidate) {
        lock();
        return appendLocked(candidate);
    }

    /**
     * {@link #append} 와 같되, 잠근 뒤 그 Universe 의 미판정 Suggestion 을 {@code refuse} 에 넘겨 그것이 던지면 붙이지 않는다.
     * 대기 중인 것을 보고 붙일지 정하는 호출자는 이것으로 붙인다 — 잠그기 전에 읽고 정하면 같은 순간의 두 후보가 서로를 못 보고
     * 둘 다 붙는다.
     */
    @Transactional
    public Suggestion appendUnless(Suggestion candidate, Consumer<List<Suggestion>> refuse) {
        lock();
        refuse.accept(listPending(candidate.universeId()));
        return appendLocked(candidate);
    }

    private Suggestion appendLocked(Suggestion candidate) {
        List<Suggestion> list = new ArrayList<>(
                readToRewrite(candidate.universeId(), candidate.workflowId(), candidate.source()));
        Suggestion numbered = candidate.withIndex(list.size());
        list.add(numbered);
        write(candidate.universeId(), candidate.workflowId(), candidate.source(), list);
        return numbered;
    }

    /** 돌려준 목록은 고칠 수 없다 — 다음 호출과 함께 쓴다. */
    @Transactional(readOnly = true)
    public List<Suggestion> listUniverse(Long universeId) {
        if (universeId == null) return List.of();
        // 함정: 도장을 목록보다 먼저 읽는다. 거꾸로 읽으면 그 사이 커밋된 쓰기의 새 도장 아래 옛 목록이 남는다.
        String stamp = universeConfigRepository.findById(universeId)
                .map(UniverseConfig::getSuggestionQueueStamp).orElse(null);
        Cached cached = queues.get(universeId);
        if (stamp != null && cached != null && stamp.equals(cached.stamp())) {
            return cached.queue();
        }
        List<Suggestion> queue = readUniverse(universeId);
        // 도장이 없는 Universe(도장이 생기기 전에 쓴 것만 있다)는 담지 않는다 — 무엇이 바뀌어도 알아챌 수 없다.
        if (stamp != null) {
            if (cached == null && queues.size() >= MAX_CACHED_UNIVERSES) {
                queues.keySet().stream().findAny().ifPresent(queues::remove);
            }
            queues.put(universeId, new Cached(stamp, queue));
        }
        return queue;
    }

    private List<Suggestion> readUniverse(Long universeId) {
        List<String> ids = entityIdsOf(universeId);
        if (ids.isEmpty()) return List.of();
        Map<String, Map<String, String>> rows = textStoreService.readBatchMultiField(
                TextStoreEntityType.SUGGESTION, ids, FIELDS);
        List<Suggestion> out = new ArrayList<>();
        rows.forEach((id, fields) -> fields.forEach((field, json) -> out.addAll(parse(id, field, json))));
        return Collections.unmodifiableList(out);
    }

    /**
     * Universe 의 미판정 Suggestion. 짝 필드가 없는 entity(짝 필드가 생기기 전에 쓴 것)는 목록 전체를 읽어 걸러, 그 목록이 다시
     * 쓰일 때까지 {@link #listUniverse} 와 같은 값을 돌려준다.
     */
    @Transactional(readOnly = true)
    public List<Suggestion> listPending(Long universeId) {
        if (universeId == null) return List.of();
        List<String> ids = entityIdsOf(universeId);
        if (ids.isEmpty()) return List.of();
        Map<String, Map<String, String>> open = textStoreService.readBatchMultiField(
                TextStoreEntityType.SUGGESTION, ids, OPEN_FIELDS);
        List<Suggestion> out = new ArrayList<>();
        open.forEach((id, fields) -> fields.forEach((field, json) -> out.addAll(parse(id, field, json))));
        List<String> unpaired = ids.stream().filter(id -> !open.containsKey(id)).toList();
        if (!unpaired.isEmpty()) {
            textStoreService.readBatchMultiField(TextStoreEntityType.SUGGESTION, unpaired, FIELDS)
                    .forEach((id, fields) -> fields.forEach(
                            (field, json) -> out.addAll(pendingOf(parse(id, field, json)))));
        }
        return out;
    }

    /** 한 turn 에 남은 Suggestion — 출처 모두. */
    @Transactional(readOnly = true)
    public List<Suggestion> listTurn(Long universeId, String workflowId) {
        List<Suggestion> out = new ArrayList<>();
        for (Suggestion.Source source : Suggestion.Source.values()) {
            out.addAll(read(universeId, workflowId, source));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<Suggestion> find(Long universeId, String workflowId,
                                             Suggestion.Source source, int index) {
        return read(universeId, workflowId, source).stream().filter(c -> c.index() == index).findFirst();
    }

    /** 후보 하나를 갈아 끼운다. 자리는 (출처, 번호)로 찾는다. */
    @Transactional
    public void replace(Suggestion updated) {
        lock();
        List<Suggestion> list = new ArrayList<>(
                readToRewrite(updated.universeId(), updated.workflowId(), updated.source()));
        list.replaceAll(c -> c.index() == updated.index() ? updated : c);
        write(updated.universeId(), updated.workflowId(), updated.source(), list);
    }

    /**
     * 모든 Suggestion 목록의 쓰기와 판정을 이 트랜잭션이 끝날 때까지 한 줄로 세운다. 읽고-판정하고-쓰는 호출자는 트랜잭션의 첫
     * 조회로 부르거나 트랜잭션을 READ COMMITTED 로 열어야 그 뒤의 읽기가 잠금 뒤의 최신본이다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock() {
        namedLock.fence(SchedulerLock.LOCK_SUGGESTION);
    }

    /** 다른 반영이 이 Suggestion 을 잡고 있다 — lease 가 지난 표시는 없는 것으로 본다. */
    @Transactional(readOnly = true)
    public boolean isApplying(Suggestion s) {
        return leaseService.isHeld(applyingKey(s));
    }

    /** 반영 중으로 표시한다 — false 면 다른 반영이 이미 잡고 있다. 반영이 끝나면 {@link #clearApplying}. */
    @Transactional
    public boolean tryMarkApplying(Suggestion s) {
        return leaseService.tryAcquire(applyingKey(s), leaseService.self(), APPLYING_LEASE.toSeconds());
    }

    /** 이 instance 가 잡은 표시만 거둔다 — 반영은 한 요청 안에서 잡고 거두므로 소유자가 같다. */
    @Transactional
    public void clearApplying(Suggestion s) {
        leaseService.release(applyingKey(s), leaseService.self());
    }

    private static String applyingKey(Suggestion s) {
        return APPLYING_KEY_PREFIX + entityId(s.universeId(), s.workflowId()) + ":" + s.source().name() + ":" + s.index();
    }

    @Transactional
    public void deleteUniverse(Long universeId) {
        // 목록 표가 아니라 Universe 앞부분으로 지운다 — 표에 없는 목록(기동 보정이 건너뛴 긴 workflowId, 보정 전에 해체한 Universe)도
        // 함께 가야 한다.
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.SUGGESTION, universeId + ":");
        turnRepository.deleteUniverse(universeId);
        // 도장도 비운다 — 남으면 다른 instance 가 풀어 둔 지운 큐를 계속 돌려준다.
        universeConfigRepository.findById(universeId).ifPresent(row -> row.setSuggestionQueueStamp(null));
        queues.remove(universeId);
    }

    private List<Suggestion> read(Long universeId, String workflowId, Suggestion.Source source) {
        String entityId = entityId(universeId, workflowId);
        return parse(entityId, source.name(),
                textStoreService.read(TextStoreEntityType.SUGGESTION, entityId, source.name()));
    }

    // 읽은 목록을 고쳐 통째로 다시 쓰는 길은 이것으로 읽는다 — 못 읽은 목록을 빈 목록으로 읽고 다시 쓰면 앞의 후보와 그 판정이
    // 지워지고, 번호 0 이 다시 쓰여 남은 반영 중 표시가 다른 후보를 가리킨다.
    private List<Suggestion> readToRewrite(Long universeId, String workflowId, Suggestion.Source source) {
        String entityId = entityId(universeId, workflowId);
        String json = textStoreService.read(TextStoreEntityType.SUGGESTION, entityId, source.name());
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, LIST_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Suggestion 목록을 읽지 못해 다시 쓰지 않는다 (" + entityId + ", "
                    + source.name() + "): " + e.getMessage(), e);
        }
    }

    private void write(Long universeId, String workflowId, Suggestion.Source source,
                       List<Suggestion> candidates) {
        String entityId = entityId(universeId, workflowId);
        textStoreService.write(TextStoreEntityType.SUGGESTION, entityId, source.name(), toJson(candidates));
        textStoreService.write(TextStoreEntityType.SUGGESTION, entityId, source.name() + OPEN_SUFFIX,
                toJson(pendingOf(candidates)));
        pairOthers(entityId, source);
        // 쓰기는 모두 lock() 아래라 있는지 보고 넣는 두 문장이 다른 쓰기와 겹치지 않는다.
        if (!turnRepository.existsByUniverseIdAndWorkflowId(universeId, workflowId)) {
            turnRepository.insert(universeId, workflowId);
        }
        universeConfigRepository.editRow(universeId, row -> row.setSuggestionQueueStamp(UUID.randomUUID().toString()));
    }

    // 직렬화 실패만 감싼다 — text_store 의 예외까지 감싸면 GlobalExceptionHandler 와 호출자가 실패의 종류를 잃는다.
    private String toJson(List<Suggestion> list) {
        try {
            return objectMapper.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Suggestion 을 쓰지 못했다: " + e.getMessage(), e);
        }
    }

    // 짝 없이 남은 다른 출처의 목록에 짝을 채운다 — 짝 필드가 있는 entity 는 모든 목록이 짝을 가진다는 약속을 지킨다.
    private void pairOthers(String entityId, Suggestion.Source written) {
        for (Suggestion.Source other : Suggestion.Source.values()) {
            if (other == written || textStoreService.exists(TextStoreEntityType.SUGGESTION, entityId,
                    other.name() + OPEN_SUFFIX)) {
                continue;
            }
            String json = textStoreService.read(TextStoreEntityType.SUGGESTION, entityId, other.name());
            if (json == null || json.isBlank()) continue;
            textStoreService.write(TextStoreEntityType.SUGGESTION, entityId, other.name() + OPEN_SUFFIX,
                    toJson(pendingOf(parse(entityId, other.name(), json))));
        }
    }

    private static List<Suggestion> pendingOf(List<Suggestion> list) {
        return list.stream().filter(s -> s.status() == Suggestion.Status.PENDING).toList();
    }

    // 못 읽은 목록은 빈 목록으로 읽는다 — 한 행이 깨졌다고 큐 전체가 서지 않으면 안 된다. 다시 쓰는 길은 readToRewrite.
    private List<Suggestion> parse(String entityId, String field, String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, LIST_TYPE);
        } catch (Exception e) {
            log.warn("Suggestion 목록을 읽지 못했다 (건너뜀) - entityId={}, field={}: {}", entityId, field,
                    e.getMessage());
            return List.of();
        }
    }
}
