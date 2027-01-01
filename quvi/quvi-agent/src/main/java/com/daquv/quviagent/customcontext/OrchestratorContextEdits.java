package com.daquv.quviagent.customcontext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * Orchestrator 의 도구가 memory·skill 을 읽고 쓰는 길 — 그 턴을 연 사람이 할 수 있는 것만. 보이는 것은 {@link #visible} 한 곳이 정하고(켜진
 * 조직 항목, 그 턴에 적용되는 Group 의 켜진 항목, 그 사람의 켜진 개인 항목), 고치고 지우는 대상은 그 목록에서만 찾는다.
 *
 * <p>불변식: 개인 항목을 새로 만들지 않고, 켜거나 끄지 않는다. 개인 항목의 쓰기는 고치기 직전의 commit 과 한 트랜잭션이다 — 거절되면 commit 도
 * 남지 않는다. 조직·Group 항목은 Approval Request 로만 바꾼다. 사람이 없는 턴({@code person} 이 null)은 아무것도 보지도 쓰지도 않는다.
 *
 * <p>계약: 개인 항목의 쓰기와 {@code pressed} 인 신청은 사람이 확인 카드를 승인한 뒤에만 부른다 — 카드는 부르는 쪽(도구)이 세운다.
 */
@Service
public class OrchestratorContextEdits {

    private final CustomContexts contexts;
    private final CustomContextChanges changes;
    private final PersonalContextCommits commits;
    private final Accounts accounts;
    private final AuditLog audit;
    private final Memberships memberships;
    private final Groups groups;

    OrchestratorContextEdits(CustomContexts contexts, CustomContextChanges changes, PersonalContextCommits commits,
                             Accounts accounts, AuditLog audit, Memberships memberships, Groups groups) {
        this.contexts = contexts;
        this.changes = changes;
        this.commits = commits;
        this.accounts = accounts;
        this.audit = audit;
        this.memberships = memberships;
        this.groups = groups;
    }

    /**
     * 도구가 보는 항목 하나 — 본문까지. {@code description} 은 skill 의 적용 조건이고 memory 면 null 이다. {@code groupId}·{@code groupName}
     * 은 Group 항목에만 있다.
     */
    public record Visible(String id, Ownership ownership, CustomContextKind kind, String name, String description,
                          String body, String groupId, String groupName) {
    }

    /** 어느 Universe 에도 서지 않은 대화의 턴 — 어느 Universe 에도 닿지 않는 Group 만 적용된다. */
    @Transactional(readOnly = true)
    public List<Visible> visible(String person) {
        return visible(person, null);
    }

    /**
     * 조직 항목이 먼저(등록 순), 그다음 그 턴에 적용되는 Group 의 것(Group 이름 순, 등록 순), 그다음 그 사람의 것 가운데 Orchestrator 에
     * 실리는 것(quvi-data 가 싣는 순). 사람이 없거나 쓸 수 없는 계정이면 비어 있다.
     *
     * @param universeId 대화가 선 Universe — null 이면 어느 Universe 에도 서지 않았다
     */
    @Transactional(readOnly = true)
    public List<Visible> visible(String person, Long universeId) {
        if (person == null || person.isBlank() || accounts.usable(person).isEmpty()) {
            return List.of();
        }
        List<Visible> out = new ArrayList<>();
        // 꺼진 항목은 도구가 할 수 있는 일이 없다(켜고 끄는 것은 사람의 일) — 보이면 고치려다 거절당하는 왕복이 매 턴 쌓인다.
        if (changes.showsOrganization(person)) {
            for (CustomContexts.Stored s : contexts.stored(Ownership.ORGANIZATION, Ownership.ORGANIZATION_KEY)) {
                add(out, s, null);
            }
        }
        List<Long> applying = memberships.applying(person, universeId);
        if (!applying.isEmpty()) {
            Map<Long, String> names = groups.liveNames();
            for (Long g : applying) {
                for (CustomContexts.Stored s : contexts.stored(Ownership.GROUP, String.valueOf(g))) {
                    add(out, s, names.get(g));
                }
            }
        }
        for (CustomContexts.Stored s : contexts.stored(Ownership.PERSON, person)) {
            add(out, s, null);
        }
        return out;
    }

    /** 그 턴에 적용되는 Group — id → 이름, 이름 순. 사람이 없거나 쓸 수 없는 계정이면 비어 있다. */
    @Transactional(readOnly = true)
    public Map<String, String> applyingGroups(String person, Long universeId) {
        Map<String, String> out = new LinkedHashMap<>();
        if (person == null || person.isBlank() || accounts.usable(person).isEmpty()) {
            return out;
        }
        Map<Long, String> names = groups.liveNames();
        memberships.applying(person, universeId).forEach(g -> out.put(String.valueOf(g), names.get(g)));
        return out;
    }

    private static void add(List<Visible> out, CustomContexts.Stored s, String groupName) {
        if (s.on()) {
            out.add(new Visible(String.valueOf(s.id()), s.ownership(), s.kind(), s.name(), s.description(), s.body(),
                    s.ownership() == Ownership.GROUP ? s.ownerKey() : null, groupName));
        }
    }

    // ===== 그 사람의 것 — 카드가 승인된 뒤 =====

    /**
     * 그 사람의 개인 항목을 고친다 — 바로 전에 그 사람의 commit 을 같은 트랜잭션에서 찍는다.
     *
     * @param newName null 이면 이름을 그대로 둔다
     * @return 찍은 commit — 지금 상태가 마지막 commit 과 같아 찍지 않았으면 비어 있다(그 commit 이 되돌릴 자리다)
     */
    @Transactional
    public Optional<CustomContextApi.Commit> editOwn(String person, String itemId, String newName, String description,
                                                     String body) {
        String target = "custom-context:person:" + itemId;
        return refusedAs(person, target, () -> {
            Visible item = requireVisible(person, itemId, Ownership.PERSON);
            Optional<CustomContextApi.Commit> taken = commits.commit(person,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.editPerson(person, person, Long.valueOf(item.id()), newName, description, body);
            taken.ifPresent(c -> changed(person, "custom-context-commit:" + c.id(), "commit"));
            return taken;
        });
    }

    /** 그 사람의 개인 항목을 지운다 — {@link #editOwn} 과 같이 바로 전에 commit 을 찍는다. */
    @Transactional
    public Optional<CustomContextApi.Commit> deleteOwn(String person, String itemId) {
        String target = "custom-context:person:" + itemId;
        return refusedAs(person, target, () -> {
            Visible item = requireVisible(person, itemId, Ownership.PERSON);
            Optional<CustomContextApi.Commit> taken = commits.commit(person,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.deletePerson(person, person, Long.valueOf(item.id()));
            taken.ifPresent(c -> changed(person, "custom-context-commit:" + c.id(), "commit"));
            return taken;
        });
    }

    // ===== 조직·Group 의 것 — Approval Request =====

    /** 자기 변경을 다른 사람의 승인 없이 적용하는 사람인가 — 그러면 신청하기 전에 확인 카드로 묻는다. */
    public boolean appliesOwnSharedChange(String person) {
        return changes.wouldApplyOwn(person);
    }

    /** 조직·Group 항목의 변경을 신청할 수 있는 사람인가 — 아니면 신청이 거절되므로 묻지 않는다. */
    public boolean mayRequestShared(String person) {
        return changes.mayRequest(person);
    }

    /**
     * 조직 항목, 또는 {@code groupId} 의 Group 항목의 등록을 그 사람 이름으로 신청한다 — 승인되면 켜진 채 실린다. 쓰기 권한이 없으면
     * 거절한다.
     *
     * @param groupId null 이면 조직 항목이다. 아니면 그 턴에 적용되는 Group 이어야 한다
     * @param pressed 그 사람이 확인 카드를 승인했는가 — 그때만 자기 변경을 바로 적용하는 사람의 신청이 승인된 채 돌아온다. 아니면
     *                누구의 신청이든 PENDING 이다
     */
    @Transactional
    public CustomContextApi.Change requestCreate(String person, Long universeId, String groupId, CustomContextKind kind,
                                                 String name, String description, String body,
                                                 boolean pressed) {
        String target = groupId == null ? "custom-context:organization" : "custom-context:group:" + groupId;
        return refusedAs(person, target, () -> {
            if (groupId != null && !memberships.applying(person, universeId).contains(Long.valueOf(groupId))) {
                throw new CustomContextRejected("customContext.groupNotFound", 404, "no such Group applies");
            }
            return request(person, new CustomContextApi.ChangeInput("CREATE", null, kind.name(), name,
                    description, body, true, groupId), pressed);
        });
    }

    /**
     * @param seen    도구가 읽은 항목 — 카드에 보인 것과 지금 것이 다르면 거절한다
     * @param newName null 이면 이름을 그대로 둔다
     * @param pressed {@link #requestCreate} 와 같다
     */
    @Transactional
    public CustomContextApi.Change requestEdit(String person, Long universeId, Visible seen, String newName,
                                               String description, String body, boolean pressed) {
        return refusedAs(person, sharedTarget(person, universeId, seen.id()), () -> {
            Visible item = requireAsSeen(person, universeId, seen);
            return request(person, new CustomContextApi.ChangeInput("EDIT", item.id(), null, newName, description,
                    body, null, item.groupId()), pressed);
        });
    }

    /** 인자는 {@link #requestEdit} 과 같다. */
    @Transactional
    public CustomContextApi.Change requestDelete(String person, Long universeId, Visible seen, boolean pressed) {
        return refusedAs(person, sharedTarget(person, universeId, seen.id()), () -> {
            Visible item = requireAsSeen(person, universeId, seen);
            return request(person, new CustomContextApi.ChangeInput("DELETE", item.id(), null, null, null, null,
                    null, item.groupId()), pressed);
        });
    }

    private CustomContextApi.Change request(String person, CustomContextApi.ChangeInput in, boolean pressed) {
        return pressed ? changes.request(person, in) : changes.requestPending(person, in);
    }

    // ===== 공통 =====

    // 대상은 도구가 본 목록에서만 — 다른 목록으로 고른 id(다른 사람의 것·꺼진 것·적용되지 않는 Group 의 것)는 없는 것과 같다.
    private Visible requireVisible(String person, String itemId, Ownership ownership) {
        return visible(person).stream().filter(v -> v.id().equals(itemId) && v.ownership() == ownership).findFirst()
                .orElseThrow(CustomContextRejected::notFound);
    }

    // 거절 줄의 대상 — Group 항목이면 그 Group 도 적는다. 찾지 못한 id 는 조직의 것으로 적는다(도구가 그렇게 불렀다).
    private String sharedTarget(String person, Long universeId, String itemId) {
        return visible(person, universeId).stream().filter(v -> v.id().equals(itemId) && v.groupId() != null)
                .findFirst().map(v -> "custom-context:group:" + v.groupId() + ":" + itemId)
                .orElse("custom-context:organization:" + itemId);
    }

    // 카드가 기다리는 동안 다른 사람이 고쳤으면 그 위에 적용하지 않는다 — 누른 사람이 보지 못한 변경을 말없이 되돌린다.
    private Visible requireAsSeen(String person, Long universeId, Visible seen) {
        Visible item = visible(person, universeId).stream()
                .filter(v -> v.id().equals(seen.id()) && v.ownership().shared())
                .findFirst().orElseThrow(CustomContextRejected::notFound);
        if (!item.equals(seen)) {
            throw CustomContextRejected.conflict("customContext.changeStale",
                    "the item changed after it was read; read it again and ask against the item as it is");
        }
        return item;
    }

    // 사람이 없는 턴은 쓰지 않는다. 거절은 화면의 문과 같이 감사에 한 줄 남는다 — 감사는 제 트랜잭션이라 물러나는 쓰기와 함께 사라지지 않는다.
    private <T> T refusedAs(String person, String target, Supplier<T> work) {
        if (person == null || person.isBlank()) {
            throw CustomContextRejected.forbidden("no person is present in this turn");
        }
        try {
            return work.get();
        } catch (CustomContextRejected e) {
            audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.CUSTOM_CONTEXT_REFUSED,
                    target, null, e.code(), null, null));
            throw e;
        }
    }

    private void changed(String actor, String target, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED, target,
                null, what, null, null));
    }
}
