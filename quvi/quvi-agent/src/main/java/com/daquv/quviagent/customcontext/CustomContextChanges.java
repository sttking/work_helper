package com.daquv.quviagent.customcontext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.QuringCustomContextChange.Action;
import com.daquv.quviagent.customcontext.QuringCustomContextChange.State;
import com.daquv.quviagent.group.GroupDeletions;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 조직·Group memory·skill 의 Approval Request — 조직 항목과 Group 항목이 바뀌는 길은 이것 하나다. Group 항목도 조직 항목과 같은 규칙을
 * 따르고(같은 권한·같은 결정), 주인만 그 Group 이다. Group 을 지우면 그 Group 의 항목이 사라지고 PENDING 신청은 거둔다. 신청은 아무것도 싣지 않고, 승인이 변경을 같은 걸음에
 * 저장한다. 결정할 자격은 결정할 때마다 그 순간의 계정으로 다시 읽는다.
 *
 * <p>불변식: 아무도 PENDING 인 자기 신청을 결정하지 못한다 — 자기 변경을 곧바로 적용하는 길은 신청하는 순간 그 사람이 쥔
 * {@code quring.shared-context.maintain} 하나다. PENDING 이 아닌 신청은 결정되지 않는다. 신청한 뒤 항목이 바뀌었거나 지워졌으면(등록이면
 * 같은 이름이 생겼으면) 승인은 거절된다 — 그 위에 적용하면 더 새 변경을 말없이 되돌린다.
 */
@Service
public class CustomContextChanges implements GroupDeletions {

    private static final String TEXT_TYPE = "customContextChange";
    private static final String BEFORE = "before";
    private static final String AFTER = "after";
    private static final String GROUP_DELETED = "group-deleted";

    /** 신청이 바꾸는 항목의 주인 — 조직이거나 Group 하나. */
    record Owner(Ownership ownership, String key) {
        static final Owner ORGANIZATION = new Owner(Ownership.ORGANIZATION, Ownership.ORGANIZATION_KEY);

        static Owner group(Long groupId) {
            return new Owner(Ownership.GROUP, String.valueOf(groupId));
        }

        String target() {
            return ownership == Ownership.GROUP ? "custom-context:group:" + key : "custom-context:organization";
        }
    }

    private final QuringCustomContextChangeRepository changes;
    private final CustomContexts contexts;
    private final LongTexts texts;
    private final Permissions permissions;
    private final Accounts accounts;
    private final ObjectMapper json;
    private final AuditLog audit;
    private final Groups groups;

    CustomContextChanges(QuringCustomContextChangeRepository changes, CustomContexts contexts, LongTexts texts,
                         Permissions permissions, Accounts accounts, ObjectMapper json, AuditLog audit,
                         Groups groups) {
        this.changes = changes;
        this.groups = groups;
        this.contexts = contexts;
        this.texts = texts;
        this.permissions = permissions;
        this.accounts = accounts;
        this.json = json;
        this.audit = audit;
    }

    /**
     * 자기 변경을 다른 사람의 승인 없이 적용하는 사람 — Semantic Layer Maintainer 가 자기 Pull Request 를 merge 하는 자리다. 그 신청은
     * 곧바로 그 사람이 승인한 Approval Request 로 적용되고, 신청과 승인이 둘 다 남는다. 권한은 신청할 때마다 그 순간의 계정으로 읽는다.
     */
    private boolean appliesWithoutApproval(String person) {
        return permissions.holds(person, CustomContextPermissions.SHARED_CONTEXT_MAINTAIN);
    }

    /** 지금 {@link #request} 를 부르면 곧바로 적용되는 사람인가 — 쓰기 권한이 없으면 신청부터 거절되므로 아니다. */
    boolean wouldApplyOwn(String person) {
        return mayRequest(person) && appliesWithoutApproval(person);
    }

    boolean mayRequest(String person) {
        return permissions.holds(person, CustomContextPermissions.SHARED_CONTEXT_WRITE);
    }

    // ===== 신청 =====

    /** 계약: 그 사람이 직접 누른 변경에만 부른다 — 바로 적용할 권한을 쥐었으면 여기서 적용된다. */
    @Transactional
    public CustomContextApi.Change request(String actor, CustomContextApi.ChangeInput in) {
        return request(actor, in, true);
    }

    /** 사람이 누르지 않은 신청 — 누구의 이름이든 PENDING 으로 남는다. */
    @Transactional
    public CustomContextApi.Change requestPending(String actor, CustomContextApi.ChangeInput in) {
        return request(actor, in, false);
    }

    private CustomContextApi.Change request(String actor, CustomContextApi.ChangeInput in, boolean pressed) {
        requireUsable(actor);
        if (!permissions.admit(actor, CustomContextPermissions.SHARED_CONTEXT_WRITE)) {
            throw CustomContextRejected.forbidden("changing the organization's memories and skills needs its permission");
        }
        Action action = parse(Action.class, in.action(), "action");
        Owner owner = ownerOf(in.groupId());
        QuringCustomContextChange change = switch (action) {
            case CREATE -> create(actor, owner, in);
            case EDIT -> edit(actor, owner, in);
            case ON, OFF, DELETE -> simple(actor, owner, action, in);
            case UNREAD -> throw newerVersion();
        };
        audit(actor, change, "request");
        if (pressed && appliesWithoutApproval(actor)) {
            approve(actor, change.getChangeId(), true);
        }
        return view(changes.findById(change.getChangeId()).orElseThrow());
    }

    // Group 의 항목이면 그 Group 이 살아 있어야 한다 — 지운 Group 의 id 로 새 주인을 세우지 않는다.
    private Owner ownerOf(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            return Owner.ORGANIZATION;
        }
        Long id = parseId(groupId);
        if (groups.live(id).isEmpty()) {
            throw new CustomContextRejected("customContext.groupNotFound", 404, "no such Group");
        }
        return Owner.group(id);
    }

    private QuringCustomContextChange create(String actor, Owner owner, CustomContextApi.ChangeInput in) {
        CustomContextKind kind = parse(CustomContextKind.class, in.kind(), "kind");
        String name = CustomContextRules.normalizeName(in.name());
        CustomContextRules.requireRegistrable(owner.ownership(), kind, name, in.description(), in.body());
        requireFreeName(owner, name, null);
        // 화면이 만든 조직 항목은 꺼진 채 태어난다 — 켜기는 따로 정하는 일이다. 켜서 신청하면 승인과 함께 켜진다.
        ItemValues after = new ItemValues(kind, name, kind == CustomContextKind.SKILL ? in.description() : null,
                in.body(), Boolean.TRUE.equals(in.on()));
        return save(owner, Action.CREATE, null, null, kind, name, null, after, actor);
    }

    private QuringCustomContextChange edit(String actor, Owner owner, CustomContextApi.ChangeInput in) {
        QuringCustomContext item = requireSharedItem(owner, in.itemId());
        ItemValues before = current(item);
        CustomContextRules.requireBody(owner.ownership(), in.body());
        CustomContextRules.requireCondition(item.getKind(), in.description());
        String name = item.getName();
        if (in.name() != null) {
            String normalized = CustomContextRules.normalizeName(in.name());
            if (!normalized.equals(name)) {
                CustomContextRules.requireName(normalized);
                requireFreeName(owner, normalized, item.getItemId());
                CustomContextRules.requireNotProductSkillName(item.getKind(), normalized);
                name = normalized;
            }
        }
        ItemValues after = new ItemValues(item.getKind(), name,
                item.getKind() == CustomContextKind.SKILL ? in.description() : null, in.body(), before.on());
        return save(owner, Action.EDIT, item.getItemId(), item.getRevision(), item.getKind(), name, before, after,
                actor);
    }

    private QuringCustomContextChange simple(String actor, Owner owner, Action action,
                                               CustomContextApi.ChangeInput in) {
        QuringCustomContext item = requireSharedItem(owner, in.itemId());
        ItemValues before = current(item);
        ItemValues after = switch (action) {
            case ON -> before.withOn(true);
            case OFF -> before.withOn(false);
            default -> null;
        };
        return save(owner, action, item.getItemId(), item.getRevision(), item.getKind(), item.getName(), before, after,
                actor);
    }

    private QuringCustomContextChange save(Owner owner, Action action, Long itemId, Long revision,
                                             CustomContextKind kind, String name, ItemValues before, ItemValues after,
                                             String actor) {
        QuringCustomContextChange row = changes.saveAndFlush(QuringCustomContextChange.builder().action(action)
                .itemId(itemId).kind(kind).name(name).baseRevision(revision).requestedBy(actor)
                .requestedAt(contexts.now()).ownership(owner.ownership()).ownerKey(owner.key()).build());
        String id = String.valueOf(row.getChangeId());
        if (before != null) {
            texts.write(TEXT_TYPE, id, BEFORE, toJson(before));
        }
        if (after != null) {
            texts.write(TEXT_TYPE, id, AFTER, toJson(after));
        }
        return row;
    }

    // ===== 결정 =====

    @Transactional
    public CustomContextApi.Change approve(String actor, Long changeId) {
        return approve(actor, changeId, false);
    }

    private CustomContextApi.Change approve(String actor, Long changeId, boolean ownChangeApplies) {
        QuringCustomContextChange change = requireDecidable(actor, changeId, ownChangeApplies);
        // 먼저 PENDING 을 가져간다 — 둘이 함께 승인해도 하나만 적용한다. 적용이 거절되면 트랜잭션째 물러나 PENDING 으로 남는다.
        if (changes.decide(changeId, State.PENDING, State.APPROVED, actor, contexts.now()) == 0) {
            throw notPending();
        }
        ItemValues after = values(changeId, AFTER);
        Ownership ownership = change.owner();
        String ownerKey = change.ownerKeyOrOrganization();
        if (ownership == Ownership.GROUP && groups.live(Long.valueOf(ownerKey)).isEmpty()) {
            throw CustomContextRejected.conflict("customContext.changeStale", "the Group was deleted after this was asked");
        }
        boolean applied = switch (change.getAction()) {
            case CREATE -> {
                if (contexts.nameTaken(ownership, ownerKey, after.name(), null)) {
                    yield false;
                }
                QuringCustomContext created = contexts.createShared(change.getRequestedBy(), actor, ownership,
                        ownerKey, after.kind(), after.name(), after.description(), after.body(), after.on());
                changes.placeItem(changeId, created.getItemId());
                yield true;
            }
            case EDIT, ON, OFF -> contexts.applyShared(change.getRequestedBy(), actor, change.getItemId(),
                    change.getBaseRevision(), after.name(), after.description(), after.body(), after.on());
            case DELETE -> contexts.deleteShared(change.getItemId(), change.getBaseRevision());
            case UNREAD -> throw newerVersion();
        };
        if (!applied) {
            throw CustomContextRejected.conflict("customContext.changeStale",
                    "the item changed after this was asked; the requester asks again against the item as it is");
        }
        audit(actor, change, "approve");
        return view(changes.findById(changeId).orElseThrow());
    }

    @Transactional
    public CustomContextApi.Change decline(String actor, Long changeId) {
        QuringCustomContextChange change = requireDecidable(actor, changeId, false);
        if (changes.decide(changeId, State.PENDING, State.DECLINED, actor, contexts.now()) == 0) {
            throw notPending();
        }
        audit(actor, change, "decline");
        return view(changes.findById(changeId).orElseThrow());
    }

    /** 신청한 사람이 PENDING 인 자기 신청을 거둔다. */
    @Transactional
    public CustomContextApi.Change cancel(String actor, Long changeId) {
        requireUsable(actor);
        QuringCustomContextChange change = changes.findById(changeId).orElseThrow(CustomContextRejected::notFound);
        if (!change.getRequestedBy().equals(actor)) {
            if (!maySee(actor, change)) {
                throw CustomContextRejected.notFound();
            }
            throw CustomContextRejected.forbidden("only the requester cancels an Approval Request");
        }
        if (changes.decide(changeId, State.PENDING, State.CANCELED, actor, contexts.now()) == 0) {
            throw notPending();
        }
        audit(actor, change, "cancel");
        return view(changes.findById(changeId).orElseThrow());
    }

    // 표의 위에서부터 — 쓸 수 없는 계정, 신청한 사람, 권한 없음, PENDING 아님 순으로 거절한다.
    private QuringCustomContextChange requireDecidable(String actor, Long changeId, boolean ownChangeApplies) {
        requireUsable(actor);
        QuringCustomContextChange change = changes.findById(changeId).orElseThrow(CustomContextRejected::notFound);
        if (!ownChangeApplies && change.getRequestedBy().equals(actor)) {
            throw CustomContextRejected.forbidden("no one decides their own Approval Request");
        }
        if (!ownChangeApplies && !permissions.admit(actor, CustomContextPermissions.SHARED_CONTEXT_APPROVE)) {
            throw CustomContextRejected.forbidden("deciding an Approval Request needs its permission");
        }
        if (change.getState() != State.PENDING) {
            throw notPending();
        }
        if (change.getAction() == Action.UNREAD || change.getKind() == CustomContextKind.UNREAD
                || change.owner() == Ownership.UNREAD) {
            throw newerVersion();
        }
        return change;
    }

    static CustomContextRejected newerVersion() {
        return CustomContextRejected.conflict("customContext.newerVersion",
                "the Approval Request was written by a newer version of this server; try again once its deploy is over");
    }

    private static CustomContextRejected notPending() {
        return CustomContextRejected.conflict("customContext.notPending", "the Approval Request is not pending");
    }

    // ===== 읽기 =====

    /** 그 사람이 볼 수 있는 신청 — 자기 신청과, 쓰거나 결정할 권한을 가진 사람에게는 모두. */
    @Transactional(readOnly = true)
    public List<CustomContextApi.Change> visible(String actor, String state) {
        State wanted = state == null || state.isBlank() ? State.PENDING : parse(State.class, state, "state");
        boolean all = mayReadAll(actor);
        List<CustomContextApi.Change> out = new ArrayList<>();
        for (QuringCustomContextChange c : changes.findByStateOrderByRequestedAtAscChangeIdAsc(wanted)) {
            if (all || c.getRequestedBy().equals(actor)) {
                out.add(view(c));
            }
        }
        return out;
    }

    boolean mayReadAll(String actor) {
        return permissions.holds(actor, CustomContextPermissions.SHARED_CONTEXT_WRITE)
                || permissions.holds(actor, CustomContextPermissions.SHARED_CONTEXT_APPROVE);
    }

    /** 조직 항목을 끈 Group 의 사람에게는 보이지 않는다 — 공유 항목을 쓰거나 결정하는 사람은 그 일을 하려고 읽는다. */
    boolean showsOrganization(String person) {
        return !contexts.organizationOff(person) || mayReadAll(person);
    }

    private boolean maySee(String actor, QuringCustomContextChange change) {
        return change.getRequestedBy().equals(actor) || mayReadAll(actor);
    }

    /** 가져오기가 견주는, 그 주인에게 같은 이름을 등록하려고 PENDING 인 신청의 바꿀 값. */
    List<ItemValues> pendingCreates(Owner owner) {
        List<ItemValues> out = new ArrayList<>();
        for (QuringCustomContextChange c : changes.findByStateOrderByRequestedAtAscChangeIdAsc(State.PENDING)) {
            if (c.getAction() == Action.CREATE && c.owner() == owner.ownership()
                    && c.ownerKeyOrOrganization().equals(owner.key())) {
                out.add(values(c.getChangeId(), AFTER));
            }
        }
        return out;
    }

    /** Group 이 지워졌다 — 그 Group 의 항목을 지우고 PENDING 신청을 거둔다. Group 삭제와 같은 트랜잭션이다. */
    @Override
    public void groupDeleted(Long groupId) {
        contexts.groupDeleted(groupId);
        Owner owner = Owner.group(groupId);
        for (QuringCustomContextChange c : changes.findByStateOrderByRequestedAtAscChangeIdAsc(State.PENDING)) {
            if (c.owner() == Ownership.GROUP && c.ownerKeyOrOrganization().equals(owner.key())) {
                changes.decide(c.getChangeId(), State.PENDING, State.CANCELED, GROUP_DELETED, contexts.now());
                audit(GROUP_DELETED, c, "cancel");
            }
        }
    }

    /**
     * 가져오기가 조직 항목을 등록하는 신청 — 검사와 자기 적용은 화면의 신청과 같다(다른 변경과 같이 들어온다). 쓰기 권한은 부르는 쪽이 이미
     * 보았다. 계약: 이름이 비었는지는 부르는 쪽이 먼저 보았다 — 승인이 거절되면 가져오기 전체가 물러난다.
     */
    void requestImported(String actor, Owner owner, CustomContextKind kind, String name, String description,
                         String body, boolean on) {
        CustomContextRules.requireRegistrable(owner.ownership(), kind, name, description, body);
        QuringCustomContextChange change = save(owner, Action.CREATE, null, null, kind, name, null,
                new ItemValues(kind, name, kind == CustomContextKind.SKILL ? description : null, body, on), actor);
        audit(actor, change, "request");
        if (appliesWithoutApproval(actor)) {
            approve(actor, change.getChangeId(), true);
        }
    }

    // ===== 공통 =====

    private void requireFreeName(Owner owner, String name, Long excludeItemId) {
        String key = CustomContextRules.nameKey(name);
        if (contexts.nameTaken(owner.ownership(), owner.key(), name, excludeItemId)
                || pendingCreates(owner).stream().anyMatch(v -> CustomContextRules.nameKey(v.name()).equals(key))) {
            throw CustomContextRejected.invalid("customContext.nameTaken", "the name is already used: " + name);
        }
    }

    // 신청이 지목한 주인의 것이 아니면 없는 것과 같다 — id 하나로 다른 주인의 줄에 닿지 않게.
    private QuringCustomContext requireSharedItem(Owner owner, String itemId) {
        QuringCustomContext item = contexts.require(parseId(itemId));
        if (item.getOwnership() != owner.ownership() || !item.getOwnerKey().equals(owner.key())) {
            throw CustomContextRejected.notFound();
        }
        return item;
    }

    private ItemValues current(QuringCustomContext item) {
        return new ItemValues(item.getKind(), item.getName(), item.getDescription(), contexts.body(item.getItemId()),
                item.isOn());
    }

    private void requireUsable(String actor) {
        if (accounts.usable(actor).isEmpty()) {
            throw CustomContextRejected.forbidden("the account is not usable");
        }
    }

    private CustomContextApi.Change view(QuringCustomContextChange c) {
        String id = String.valueOf(c.getChangeId());
        ItemValues b = values(c.getChangeId(), BEFORE);
        ItemValues a = values(c.getChangeId(), AFTER);
        return new CustomContextApi.Change(id, c.getAction().name(),
                c.getItemId() == null ? null : String.valueOf(c.getItemId()), c.getKind().name(), c.getName(),
                b == null ? null : b.wire(), a == null ? null : a.wire(), c.getRequestedBy(),
                CustomContexts.epochMillis(c.getRequestedAt()), c.getState().name(), c.getDecidedBy(),
                CustomContexts.epochMillis(c.getDecidedAt()),
                c.owner() == Ownership.GROUP ? c.ownerKeyOrOrganization() : null);
    }

    private ItemValues values(Long changeId, String field) {
        String text = texts.read(TEXT_TYPE, String.valueOf(changeId), field);
        if (text == null) {
            return null;
        }
        try {
            return JsonMappers.STORED.readValue(text, ItemValues.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("an Approval Request's values are not readable: " + changeId, e);
        }
    }

    private String toJson(ItemValues values) {
        try {
            return json.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("an Approval Request's values could not be written", e);
        }
    }

    private void audit(String actor, QuringCustomContextChange change, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                "custom-context-change:" + change.getChangeId(), null, what, null, null));
    }

    static Long parseId(String id) {
        try {
            return Long.parseLong(id == null ? "" : id.strip());
        } catch (NumberFormatException e) {
            throw CustomContextRejected.notFound();
        }
    }

    static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        try {
            String name = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
            if ("UNREAD".equals(name)) {
                throw new IllegalArgumentException(name);
            }
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            throw CustomContextRejected.invalid("customContext.invalidValue", field + " is not one of the known values");
        }
    }

    /** Approval Request 가 쥐는 항목의 값 — 신청할 때의 것({@code before})과 바꿀 것({@code after}). */
    record ItemValues(CustomContextKind kind, String name, String description, String body, boolean on) {

        ItemValues withOn(boolean value) {
            return new ItemValues(kind, name, description, body, value);
        }

        CustomContextApi.ItemValues wire() {
            return new CustomContextApi.ItemValues(kind.name(), name, description, body, on);
        }
    }
}
