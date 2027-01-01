package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.storedvalue.StoredValues;
import com.daquv.quviagent.support.QuviDataWallClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 한 사람의 custom context commit — quvi-data 가 그 사람에게 두는 commit 그 자체다(quvi-data 의 긴 글 표, 사람 하나에 한 칸: {@code log} 와
 * {@code snap:<id>}). 하나는 그 사람의 사람 소유 줄 <b>전부</b>(data 쪽에만 실리는 줄까지)의 snapshot 이고, 되돌리기는 forward
 * 복원이다 — 되돌리기 직전 상태를 먼저 commit 하므로 되돌리기도 되돌릴 수 있다. 어느 쪽에서 찍은 commit 이든 다른 쪽이 목록에 보고
 * 되돌린다.
 *
 * <p>불변식: 같은 사람의 commit·되돌리기는 그 계정 줄을 잠가 줄을 선다 — quvi-data 가 잠그는 줄과 같아 두 앱이 서로 기다린다. 한 사람당 최근
 * {@value #MAX_COMMITS}개만 남는다. 항목은 이름으로 맞추고, 되살린 항목은 새 줄이다. 권한을 보지 않는다.
 *
 * <p>함정: 목록·snapshot 의 JSON 은 quvi-data 가 읽고 쓰는 모양 그대로다(칸 이름·순서·시각의 글 모양·trigger 이름). 바꾸면 한쪽이 다른 쪽의
 * commit 을 읽지 못한다.
 */
@Service
public class PersonalContextCommits {

    static final int MAX_COMMITS = 50;
    static final String LOG = "log";
    static final String SNAPSHOT_PREFIX = "snap:";

    // quvi-data 의 저장 이름 — 화면·감사에는 quring 의 이름(BEFORE_RESTORE·RESTORE)으로 낸다.
    private static final String STORED_BEFORE_RESTORE = "BEFORE_REVERT";
    private static final String STORED_RESTORE = "REVERT";
    private static final TypeReference<List<CommitHead>> LOG_TYPE = new TypeReference<>() {};
    // quvi-data 의 Spring 기본 ObjectMapper 와 같은 모양 — 시각은 ISO 글, 모르는 칸은 건너뛴다.
    private static final ObjectMapper JSON = JsonMapper.builder().addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public enum Trigger {
        MANUAL,
        /** Orchestrator 의 도구가 고치거나 지우기 직전. */
        BEFORE_AGENT_EDIT,
        BEFORE_RESTORE,
        /** 되돌리기의 결과 — {@code restoredFrom} 이 되돌린 commit 이다. */
        RESTORE;

        String stored() {
            return switch (this) {
                case BEFORE_RESTORE -> STORED_BEFORE_RESTORE;
                case RESTORE -> STORED_RESTORE;
                default -> name();
            };
        }

        static String shown(String stored) {
            if (STORED_BEFORE_RESTORE.equals(stored)) {
                return BEFORE_RESTORE.name();
            }
            return STORED_RESTORE.equals(stored) ? RESTORE.name() : stored;
        }
    }

    /** quvi-data 의 목록 한 줄. {@code at} 은 quvi-data 의 벽시계다. */
    record CommitHead(long id, LocalDateTime at, String trigger, Long revertedTo, List<String> titles) {
    }

    /** quvi-data 의 snapshot 한 항목 — 옛 snapshot 과 견주므로 모양을 바꾸면 같은 상태가 다른 snapshot 이 된다. */
    record Item(String title, String kind, String description, String body, String status, int priority,
                String agentTypes, String nodes) {
    }

    private final PersonCustomContextRepository items;
    private final QuviTexts texts;
    private final Accounts accounts;

    PersonalContextCommits(PersonCustomContextRepository items, QuviTexts texts, Accounts accounts) {
        this.items = items;
        this.texts = texts;
        this.accounts = accounts;
    }

    /** 최근 것이 앞이다. */
    @Transactional(readOnly = true)
    public List<CustomContextApi.Commit> log(String owner) {
        List<CommitHead> heads = new ArrayList<>(parseLog(owner, texts.read(QuviTexts.COMMIT, owner, LOG)));
        heads.sort(Comparator.comparingLong(CommitHead::id).reversed());
        return heads.stream().map(PersonalContextCommits::view).toList();
    }

    /** 마지막 commit 과 같으면 찍지 않는다. */
    @Transactional
    public Optional<CustomContextApi.Commit> commit(String owner, Trigger trigger) {
        accounts.lockLive(owner);
        return commit(owner, trigger, null).map(PersonalContextCommits::view);
    }

    /**
     * 그 commit 시점으로 되돌린다 — 이름이 같은 항목은 그때 값으로, 켜짐도 그때 값이다(memory 의 "node 마다 하나" 를 다시 고르지 않는다
     * — 그 시점이 이미 그 규칙 아래 있었다). 개인 컨텍스트 설정이 꺼져 있어도 된다: 등록이 아니라 복원이다.
     *
     * @return 되돌린 결과의 commit — 지금 상태가 이미 그 commit 과 같으면 비어 있다
     */
    @Transactional
    public Optional<CustomContextApi.Commit> restore(String owner, long commitId) {
        accounts.lockLive(owner);
        if (parseLog(owner, texts.read(QuviTexts.COMMIT, owner, LOG)).stream().noneMatch(h -> h.id() == commitId)) {
            throw CustomContextRejected.notFound();
        }
        List<Item> wanted = parseSnapshot(owner, commitId, texts.read(QuviTexts.COMMIT, owner,
                SNAPSHOT_PREFIX + commitId));
        commit(owner, Trigger.BEFORE_RESTORE, null);
        restore(owner, wanted);
        return commit(owner, Trigger.RESTORE, commitId).map(PersonalContextCommits::view);
    }

    /** 계정 삭제 때 — 그 사람의 commit 을 모두 지운다. */
    @Transactional
    public void purge(String owner) {
        if (owner != null && !owner.isBlank()) {
            texts.deleteEntity(QuviTexts.COMMIT, owner);
        }
    }

    // 잠근 뒤에만 부른다.
    private Optional<CommitHead> commit(String owner, Trigger trigger, Long restoredFrom) {
        List<Item> now = current(owner);
        // 최신 커밋 기준으로 읽는다 — 스냅숏이 트랜잭션 첫 읽기에 서는 DB 에서는 줄을 선 뒤에도 보통 읽기가 앞 commit 전의 목록을 준다.
        List<CommitHead> heads = new ArrayList<>(parseLog(owner, texts.readForUpdate(QuviTexts.COMMIT, owner, LOG)));
        Optional<CommitHead> last = heads.stream().max(Comparator.comparingLong(CommitHead::id));
        if (last.isPresent() && now.equals(parseSnapshot(owner, last.get().id(),
                texts.readForUpdate(QuviTexts.COMMIT, owner, SNAPSHOT_PREFIX + last.get().id())))) {
            return Optional.empty();
        }
        long id = last.map(h -> h.id() + 1).orElse(1L);
        CommitHead head = new CommitHead(id, LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE).withNano(0), trigger.stored(), restoredFrom,
                now.stream().map(Item::title).toList());
        heads.add(head);
        // 새 commit 과 같은 트랜잭션에서 가장 오래된 것부터 걷어낸다 — 되돌리기는 commit 을 둘 찍으므로 넘친 만큼 모두 지운다.
        List<CommitHead> dropped = new ArrayList<>();
        while (heads.size() > MAX_COMMITS) {
            CommitHead oldest = heads.stream().min(Comparator.comparingLong(CommitHead::id)).orElseThrow();
            heads.remove(oldest);
            dropped.add(oldest);
        }
        texts.write(QuviTexts.COMMIT, owner, SNAPSHOT_PREFIX + id, toJson(now));
        texts.write(QuviTexts.COMMIT, owner, LOG, toJson(heads));
        dropped.forEach(h -> texts.deleteField(QuviTexts.COMMIT, owner, SNAPSHOT_PREFIX + h.id()));
        return Optional.of(head);
    }

    /** 이름순 — 되살린 항목은 id 가 바뀌어 id 순서로는 같은 상태가 다른 snapshot 이 된다. */
    private List<Item> current(String owner) {
        List<PersonCustomContext> rows = items.findOwned(owner);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> bodies = texts.readMany(QuviTexts.CUSTOM_CONTEXT,
                rows.stream().map(r -> String.valueOf(r.getId())).toList(), QuviTexts.BODY);
        Map<Long, PersonPlacements.Stored> placed = PersonPlacements.of(rows, texts);
        return rows.stream().map(r -> {
            PersonPlacements.Stored stored = placed.get(r.getId());
            CustomContextPlacement.Scope scope = CustomContextPlacement.readAsStored(stored.agentTypes(),
                    stored.nodes());
            return new Item(r.getTitle(), r.getKind().name(), r.getDescription(), bodies.get(String.valueOf(r.getId())),
                    r.getStatus(), r.priorityOrZero(), CustomContextPlacement.formatAgents(scope.agents()),
                    CustomContextPlacement.portableNodes(scope.nodes(), stored.nodes()));
        }).sorted(Comparator.comparing(Item::title)).toList();
    }

    private void restore(String owner, List<Item> target) {
        if (target.stream().anyMatch(i -> StoredValues.read(CustomContextKind.class, i.kind()) == CustomContextKind.UNREAD)) {
            throw CustomContextChanges.newerVersion();
        }
        Map<String, Item> wanted = new LinkedHashMap<>();
        target.forEach(item -> wanted.put(item.title(), item));
        Map<String, PersonCustomContext> kept = new LinkedHashMap<>();
        // 지우기를 먼저 끝낸다 — 같은 이름을 다른 kind 로 되살릴 때 이름이 겹친 채 새 줄이 들지 않게.
        for (PersonCustomContext row : items.findOwned(owner)) {
            Item item = wanted.get(row.getTitle());
            if (item != null && row.getKind().name().equals(item.kind())) {
                kept.put(row.getTitle(), row);
                continue;
            }
            texts.deleteEntity(QuviTexts.CUSTOM_CONTEXT, String.valueOf(row.getId()));
            items.delete(row);
        }
        items.flush();
        // 줄의 시각은 quring 의 다른 쓰기와 같은 UTC 벽시계다 — commit 의 시각만 quvi-data 의 벽시계다.
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        for (Item item : wanted.values()) {
            boolean on = PersonCustomContext.ACTIVE.equals(item.status());
            List<String> placement = CustomContextPlacement.restored(item.agentTypes(), item.nodes());
            if (!CustomContextPlacement.nodesFit(placement.get(1))) {
                throw CustomContextRejected.invalid("customContext.invalidValue",
                        "the loading nodes of '" + item.title() + "' are too long to restore");
            }
            PersonCustomContext row = kept.get(item.title());
            if (row == null) {
                row = PersonCustomContext.builder().ownerKey(owner).kind(CustomContextKind.valueOf(item.kind()))
                        .title(item.title()).description(item.description()).priority(item.priority()).on(on)
                        .createdBy(owner).agentTypes(placement.get(0)).nodes(placement.get(1)).at(at).build();
            } else {
                row.edit(item.title(), item.description(), item.priority(), at);
                row.turn(on, at);
                items.place(row.getId(), placement.get(0), placement.get(1));
                // 이 트랜잭션의 다음 commit 이 읽는 줄은 이 사본이다 — 메모리 위의 자리도 맞춘다.
                row.place(placement.get(0), placement.get(1));
            }
            row = items.saveAndFlush(row);
            texts.write(QuviTexts.CUSTOM_CONTEXT, String.valueOf(row.getId()), QuviTexts.BODY, item.body());
        }
    }

    private static CustomContextApi.Commit view(CommitHead h) {
        Long at = h.at() == null ? null : h.at().atZone(QuviDataWallClock.QUVI_DATA_ZONE).toInstant().toEpochMilli();
        return new CustomContextApi.Commit(h.id(), at, Trigger.shown(h.trigger()), h.revertedTo(),
                h.titles() == null ? List.of() : h.titles());
    }

    private static List<CommitHead> parseLog(String owner, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(json, LOG_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the custom context commit list is not readable: " + owner, e);
        }
    }

    private static List<Item> parseSnapshot(String owner, long commitId, String json) {
        if (json == null) {
            throw new IllegalStateException("a custom context commit has no snapshot: " + owner + "/" + commitId);
        }
        try {
            return List.of(JSON.readValue(json, Item[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a custom context commit is not readable: " + owner + "/" + commitId, e);
        }
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a custom context commit could not be written", e);
        }
    }
}
