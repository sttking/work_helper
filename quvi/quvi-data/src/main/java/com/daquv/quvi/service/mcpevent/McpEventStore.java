package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.McpEventSubscriptionRow;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.McpEventSubscriptionRowRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * MCP Event 의 저장 — event 조건(요청·승인 이력 포함)은 Universe 마다 JSON 배열 하나다. 구독은 구독마다
 * {@code quvi_mcp_event_subscription} 의 한 행(있다는 것과 기한·마지막으로 받아 간 때·마지막 확인)과 text_store 본문 한 칸(나머지)이고,
 * 목록은 그 행을 Universe 로 찾는다. 구독을 한 문서에 몰지 않는 것은 구독마다 쌓인 알림과 본 키가 커서, poll 한 번이 Universe 의
 * 모든 구독을 읽고 다시 쓰게 되기 때문이다. 행만 있고 본문이 없거나 깨진 구독은 없는 것으로 접는다. 저장소 읽기 실패는 조건
 * 목록({@link #entries}, {@link #conditions})만 빈 목록으로 접고, 구독 읽기와 {@link #readableEntries}·{@link #readableConditions}
 * 는 던진다.
 *
 * <p>쓰는 쪽이 여럿이다(운영자 화면, MCP client 의 요청, 확인 tick). 모두 <b>쓰기 직전에 최신본을 다시 읽어 자기 몫만 얹는다</b> —
 * 시작 시점의 사본을 통째로 쓰면 그 사이의 다른 쪽 쓰기가 되돌아간다. 있는 문서를 바꾸는 길({@link #change},
 * {@link #changeEntries}, {@link #delete})은 Universe 행 락을 잡은 한 트랜잭션에서 읽고 쓴다 — 다시 읽기만으로는 읽기와 쓰기
 * 사이에 끼어든 다른 인스턴스의 쓰기를 막지 못한다. {@link #put} 은 새 구독에만 쓴다.
 *
 * <p>함정: 조건 목록의 쓰기 경로는 깨진 문서를 빈 목록으로 접지 않는다 — 접은 뒤 쓰면 읽지 못한 조건이 전부 지워진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpEventStore {

    static final String FIELD_CONDITIONS = "conditions";
    static final String FIELD_BODY = "body";
    // 행이 드는 값 — 본문에는 적지 않는다. 옛 본문의 같은 이름 칸은 McpEventSubscriptionTableMigration 이 행으로 옮겼다.
    static final List<String> ROW_FIELDS = List.of("expiresAt", "lastSeenAt", "lastCheckAt");
    private static final TypeReference<List<McpEventEntry>> ENTRIES = new TypeReference<>() {
    };

    private final TextStoreService textStoreService;
    private final UniverseRepository universeRepository;
    private final SecretCipher secretCipher;
    private final McpEventSubscriptionRowRepository rows;

    // ── event 조건 ──

    /** 저장된 그대로 — 요청·승인 이력까지. 화면이 읽는다. */
    public List<McpEventEntry> entries(Long universeId) {
        try {
            return readEntries(universeId);
        } catch (Exception e) {
            log.warn("[mcp-event] 조건 조회 실패; 빈 목록으로 간주 (universeId={}): {}", universeId, e.toString());
            return new ArrayList<>();
        }
    }

    /** {@link #entries} 와 같되 목록을 읽지 못하면 빈 목록으로 접지 않고 던진다 — 읽은 목록을 근거로 무언가를 지우는 쓰기 쪽이 쓴다. */
    public List<McpEventEntry> readableEntries(Long universeId) {
        return readEntries(universeId);
    }

    /**
     * 승인된 정의가 있는 조건 — 확인과 {@code events/list} 가 읽는다. 켬/끔은 여기서 거르지 않는다(꺼진 조건의 구독은 남는다).
     */
    public List<McpEventCondition> conditions(Long universeId) {
        return toConditions(entries(universeId));
    }

    /**
     * {@link #conditions} 와 같되 목록을 읽지 못하면(저장소 오류, 깨진 문서) 빈 목록으로 접지 않고 던진다 — "조건이 없다" 와 "조건을
     * 읽지 못했다" 를 가려야 하는 쪽(조건이 사라진 구독을 끝내는 확인 tick)이 쓴다.
     */
    public List<McpEventCondition> readableConditions(Long universeId) {
        return toConditions(readEntries(universeId));
    }

    private static List<McpEventCondition> toConditions(List<McpEventEntry> entries) {
        List<McpEventCondition> out = new ArrayList<>();
        for (McpEventEntry e : entries) {
            if (e.getActive() == null) continue;
            McpEventCondition live = JsonMappers.DATE_AS_STRING.convertValue(e.getActive(), McpEventCondition.class);
            live.setId(e.getId());
            live.setName(e.getName());
            live.setEnabled(e.isEnabled());
            out.add(live);
        }
        return out;
    }

    /** @return 바꾼 뒤의 목록 */
    @Transactional
    public List<McpEventEntry> changeEntries(Long universeId, Consumer<List<McpEventEntry>> change) {
        lock(universeId);
        String json = textStoreService.read(TextStoreEntityType.MCP_EVENT, String.valueOf(universeId), FIELD_CONDITIONS);
        List<McpEventEntry> list;
        try {
            list = json == null || json.isBlank() ? new ArrayList<>()
                    : new ArrayList<>(JsonMappers.DATE_AS_STRING.readValue(json, ENTRIES));
        } catch (Exception e) {
            throw new IllegalStateException("stored MCP Event conditions are unreadable; refusing to overwrite them", e);
        }
        change.accept(list);
        write(TextStoreEntityType.MCP_EVENT, String.valueOf(universeId), FIELD_CONDITIONS, list);
        return list;
    }

    // ── 구독 ──

    public Optional<McpEventSubscription> subscription(Long universeId, String id) {
        Optional<McpEventSubscriptionRow> row = rows.findByUniverseIdAndSubscriptionId(universeId, id);
        if (row.isEmpty()) return Optional.empty();
        String key = keyOf(universeId, id);
        return parseSubscription(key, textStoreService.read(TextStoreEntityType.MCP_EVENT_SUB, key, FIELD_BODY))
                .map(s -> withRow(s, row.get()));
    }

    /**
     * 한 Universe 의 구독 여럿을 한 번에 읽는다 — 없거나 깨진 구독은 결과에 없다.
     *
     * @throws RuntimeException 읽기 자체가 실패하면 — 없는 구독과 구분하려고 접지 않는다
     */
    public Map<String, McpEventSubscription> subscriptions(Long universeId, Collection<String> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<String, McpEventSubscriptionRow> rowById = rows.findByUniverseIdAndSubscriptionIdIn(universeId, ids).stream()
                .collect(Collectors.toMap(McpEventSubscriptionRow::getSubscriptionId, r -> r));
        if (rowById.isEmpty()) return Map.of();
        Map<String, String> raw = textStoreService.readBatch(TextStoreEntityType.MCP_EVENT_SUB,
                rowById.keySet().stream().map(id -> keyOf(universeId, id)).toList(), FIELD_BODY);
        Map<String, McpEventSubscription> out = new LinkedHashMap<>();
        for (String id : ids) {
            McpEventSubscriptionRow row = rowById.get(id);
            if (row == null) continue;
            String key = keyOf(universeId, id);
            parseSubscription(key, raw.get(key)).ifPresent(s -> out.put(id, withRow(s, row)));
        }
        return out;
    }

    /**
     * @throws RuntimeException 읽기 자체가 실패하면 — 빈 목록으로 접으면 구독 상한이 0개로 세고, 승인된 고침·삭제가 맞춰야 할
     *         구독을 하나도 만나지 못한다
     */
    public List<McpEventSubscription> subscriptions(Long universeId) {
        List<McpEventSubscriptionRow> found = rows.findByUniverseIdOrderBySubscriptionIdAsc(universeId);
        if (found.isEmpty()) return new ArrayList<>();
        Map<String, String> raw = textStoreService.readBatch(TextStoreEntityType.MCP_EVENT_SUB,
                found.stream().map(r -> keyOf(universeId, r.getSubscriptionId())).toList(), FIELD_BODY);
        List<McpEventSubscription> out = new ArrayList<>();
        for (McpEventSubscriptionRow row : found) {
            String key = keyOf(universeId, row.getSubscriptionId());
            parseSubscription(key, raw.get(key)).ifPresent(s -> out.add(withRow(s, row)));
        }
        return out;
    }

    public long count(Long universeId) {
        return rows.countByUniverseId(universeId);
    }

    @Transactional
    public void put(McpEventSubscription subscription) {
        // 서명 비밀은 구독·갱신 때만 새로 암호화된다. 확인·전달·Request Attribute 갱신은 읽은 그대로 다시 쓰므로, 키가 없던 때
        // 평문으로 저장된 비밀은 여기서 봉하지 않으면 키를 넣은 뒤에도 다음 갱신까지 평문으로 다시 쓰인다.
        subscription.setSecret(secretCipher.reseal(subscription.getSecret()));
        Long universeId = subscription.getUniverseId();
        String id = subscription.getId();
        ObjectNode body = JsonMappers.DATE_AS_STRING.valueToTree(subscription);
        body.remove(ROW_FIELDS);
        write(TextStoreEntityType.MCP_EVENT_SUB, keyOf(universeId, id), FIELD_BODY, body);
        LocalDateTime expiresAt = localOf(subscription.getExpiresAt());
        LocalDateTime lastSeenAt = localOf(subscription.getLastSeenAt());
        LocalDateTime lastCheckAt = localOf(subscription.getLastCheckAt());
        if (rows.update(universeId, id, expiresAt, lastSeenAt, lastCheckAt) == 0) {
            rows.insert(universeId, id, expiresAt, lastSeenAt, lastCheckAt);
        }
    }

    /**
     * 최신본에 바꿈을 얹는다. 그 사이 지워졌으면 아무것도 쓰지 않는다.
     *
     * @return 바꾼 뒤의 구독
     */
    @Transactional
    public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
        lock(universeId);
        Optional<McpEventSubscription> current = subscription(universeId, id);
        current.ifPresent(s -> {
            change.accept(s);
            put(s);
        });
        return current;
    }

    // 락 밖에서 지우면, 지우기 전에 읽어 둔 change 가 뒤이어 써서 지운 구독을 되살린다.
    @Transactional
    public void delete(Long universeId, String id) {
        lock(universeId);
        remove(universeId, id);
    }

    /** 락 안에서 최신본을 다시 읽어 {@code condition} 에 맞을 때만 지운다 — 판단과 지움 사이에 다른 쪽 쓰기가 끼어들지 못한다. */
    @Transactional
    public boolean deleteIf(Long universeId, String id, Predicate<McpEventSubscription> condition) {
        lock(universeId);
        Optional<McpEventSubscription> current = subscription(universeId, id);
        if (current.isEmpty() || !condition.test(current.get())) return false;
        remove(universeId, id);
        return true;
    }

    /** Universe 해체 — 그 Universe 의 구독 전부. */
    @Transactional
    public void deleteUniverse(Long universeId) {
        rows.deleteByUniverseId(universeId);
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.MCP_EVENT_SUB, universeId + ":");
    }

    private void remove(Long universeId, String id) {
        rows.delete(universeId, id);
        textStoreService.deleteByEntity(TextStoreEntityType.MCP_EVENT_SUB, keyOf(universeId, id));
    }

    private static McpEventSubscription withRow(McpEventSubscription s, McpEventSubscriptionRow row) {
        s.setExpiresAt(instantOf(row.getExpiresAt()));
        s.setLastSeenAt(instantOf(row.getLastSeenAt()));
        s.setLastCheckAt(instantOf(row.getLastCheckAt()));
        return s;
    }

    private static LocalDateTime localOf(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }

    private static Instant instantOf(LocalDateTime at) {
        return at == null ? null : at.atZone(ZoneId.systemDefault()).toInstant();
    }

    // 문서의 조각이 아니라 Universe 행을 잠근다 — 쓰기가 조각을 지우고 새로 넣으므로, 조각 락을 기다리던 쪽은 깨어나서 지워진 행을
    // 만나 문서가 없다고 본다. 행이 없으면(해체 중) 잠그지 않는다 — 그때는 지켜 줄 저장본도 곧 사라진다.
    private void lock(Long universeId) {
        universeRepository.lockForMcpEventWrite(universeId);
    }

    private static String keyOf(Long universeId, String id) {
        return universeId + ":" + id;
    }

    private void write(TextStoreEntityType type, String entityId, String field, Object value) {
        try {
            textStoreService.write(type, entityId, field, JsonMappers.DATE_AS_STRING.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException("could not store MCP Event data: " + e.getMessage(), e);
        }
    }

    private List<McpEventEntry> readEntries(Long universeId) {
        String json = textStoreService.read(TextStoreEntityType.MCP_EVENT, String.valueOf(universeId), FIELD_CONDITIONS);
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            List<McpEventEntry> list = JsonMappers.DATE_AS_STRING.readValue(json, ENTRIES);
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        } catch (Exception e) {
            throw new IllegalStateException("stored MCP Event conditions are unreadable (universeId=" + universeId + ")", e);
        }
    }

    private static Optional<McpEventSubscription> parseSubscription(String key, String json) {
        if (json == null || json.isBlank()) return Optional.empty();
        try {
            return Optional.ofNullable(JsonMappers.DATE_AS_STRING.readValue(json, McpEventSubscription.class));
        } catch (Exception e) {
            log.warn("[mcp-event] 구독 파싱 실패; 없는 것으로 본다 (key={}): {}", key, e.toString());
            return Optional.empty();
        }
    }
}
