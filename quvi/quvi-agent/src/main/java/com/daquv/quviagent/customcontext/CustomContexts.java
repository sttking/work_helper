package com.daquv.quviagent.customcontext;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.runtime.tool.ProductSkills;
import com.daquv.quviagent.settings.PersonalContextSetting;
import com.daquv.quviagent.store.LongTexts;

import lombok.extern.slf4j.Slf4j;

/**
 * 조직·Group·개인 memory·skill 의 저장 — 읽기, 개인 항목의 쓰기, 승인된 조직·Group 변경의 적용, 계정·Group 삭제의 정리. 누가 무엇을 할 수 있는지는 부르는
 * 쪽(화면의 문·Approval Request)이 판정하고, 여기는 등록 검사와 "memory 는 node 마다 하나만 켜진다" 를 진다.
 *
 * <p>조직·Group 항목은 quring 의 표에(각 Group 이 따로 한 소유자다), 개인 항목은 quvi-data 의 custom context 표의 그 사람 줄에 있다({@link PersonContexts}) — 그 줄은 quring
 * 만 쓴다. 개인 컨텍스트 설정은 quring 의 배포 설정이다.
 *
 * <p>불변식: 소유와 kind 는 만들 때만 정해진다. 이름은 소유자 안에서 대소문자를 가리지 않고 하나다. 조직·Group 항목은 승인으로만
 * 바뀐다 — 그 길은 {@link CustomContextChanges} 하나다.
 */
@Slf4j
@Service
public class CustomContexts implements TurnCustomContext.Source, AccountDeletions {

    static final String TEXT_TYPE = "customContext";
    static final String BODY = "body";

    private final QuringCustomContextRepository items;
    private final LongTexts texts;
    private final PersonContexts persons;
    private final PersonalContextSetting personalSetting;
    private final PersonalContextCommits commits;
    private final AuditLog audit;
    private final Memberships memberships;
    private final ObjectProvider<PickedSkills> picked;
    private final Clock clock;

    CustomContexts(QuringCustomContextRepository items, LongTexts texts, PersonContexts persons,
                   PersonalContextSetting personalSetting, PersonalContextCommits commits, AuditLog audit,
                   Memberships memberships, ObjectProvider<PickedSkills> picked) {
        this.items = items;
        this.picked = picked;
        this.memberships = memberships;
        this.texts = texts;
        this.persons = persons;
        this.personalSetting = personalSetting;
        this.commits = commits;
        this.audit = audit;
        this.clock = Clock.systemUTC();
    }

    /** 읽은 항목 하나 — 본문까지. 조직 항목은 등록 순, 개인 항목은 quvi-data 가 싣는 순서(priority, id)다. */
    record Stored(Long id, Ownership ownership, CustomContextKind kind, String name, String description, boolean on,
                  LocalDateTime updatedAt, String updatedBy, String body, String ownerKey) {

        static Stored of(QuringCustomContext r, String body) {
            return new Stored(r.getItemId(), r.getOwnership(), r.getKind(), r.getName(), r.getDescription(), r.isOn(),
                    r.getUpdatedAt(), r.getUpdatedBy(), body, r.getOwnerKey());
        }

        // quvi-data 의 줄에는 마지막으로 고친 사람이 없다 — 비워 둔다.
        static Stored of(PersonContexts.Held h) {
            PersonCustomContext r = h.row();
            return new Stored(r.getId(), Ownership.PERSON, r.getKind(), r.getTitle(), r.getDescription(), r.isOn(),
                    r.getUpdatedAt() != null ? r.getUpdatedAt() : r.getCreatedAt(), null, h.body(), null);
        }
    }

    // ===== 턴 =====

    /** Universe 없이 선 대화의 턴. */
    @Transactional(readOnly = true)
    public TurnCustomContext forTurn(String initiator) {
        return forTurn(initiator, null);
    }

    /**
     * Group 항목은 그 턴에 적용되는 Group(대화의 Universe 에 닿는 것과 어느 Universe 에도 닿지 않는 것)의 것뿐이다 — 대화의 Universe 가
     * null 이면 어느 Universe 에도 닿지 않는 Group 만 적용된다.
     */
    @Override
    @Transactional(readOnly = true)
    public TurnCustomContext forTurn(String initiator, Long sessionUniverse) {
        List<Stored> organization = organizationOff(initiator) ? List.of()
                : on(stored(Ownership.ORGANIZATION, Ownership.ORGANIZATION_KEY));
        // Group 이름 순 — 적용되는 Group 목록이 이미 그 순서다.
        List<Stored> groups = new ArrayList<>();
        if (initiator != null && !initiator.isBlank()) {
            memberships.applying(initiator, sessionUniverse)
                    .forEach(g -> groups.addAll(on(stored(Ownership.GROUP, String.valueOf(g)))));
        }
        // 개인 항목은 턴을 연 계정의 것뿐이다 — 그 계정이 없으면 누구의 것도 싣지 않는다(다른 키로 메우지 않는다).
        boolean personal = initiator != null && !initiator.isBlank() && personalEnabled();
        List<Stored> person = personal ? on(stored(Ownership.PERSON, initiator)) : List.of();
        // 마켓에서 고른 skill 은 개인 항목과 같은 자리에 선다 — 그 사람이 고른 남의 지시라, 개인 컨텍스트 설정이 막는 곳에서는 함께 막힌다.
        PickedSkills market = picked.getIfAvailable();
        List<TurnCustomContext.Item> marketSkills = personal && market != null ? market.carried(initiator) : List.of();
        return new TurnCustomContext(of(organization, CustomContextKind.MEMORY), of(groups, CustomContextKind.MEMORY),
                of(person, CustomContextKind.MEMORY), of(organization, CustomContextKind.SKILL),
                of(groups, CustomContextKind.SKILL), of(person, CustomContextKind.SKILL), marketSkills);
    }

    @Override
    public void used(String initiator, String workflowId, List<Long> marketItemIds) {
        PickedSkills market = picked.getIfAvailable();
        if (market == null || initiator == null || initiator.isBlank() || marketItemIds.isEmpty()) {
            return;
        }
        try {
            market.used(initiator, workflowId, marketItemIds);
        } catch (RuntimeException e) {
            log.warn("마켓 skill 의 사용을 세지 못했다: workflow={} {}", workflowId, e.toString());
        }
    }

    // ===== 마켓 — skill 탭이 쓰는 이 domain 의 검사와 개인 skill =====

    /** 개인 skill 과 같은 등록 검사 — 마켓 skill 은 고른 사람의 개인 자리에 실리므로 개인 상한을 따른다. */
    public static void requireMarketSkill(String name, String description, String body) {
        CustomContextRules.requireRegistrable(Ownership.PERSON, CustomContextKind.SKILL, name, description, body);
    }

    public static String skillName(String name) {
        return CustomContextRules.normalizeName(name);
    }

    public static String skillNameKey(String name) {
        return CustomContextRules.nameKey(name);
    }

    /**
     * 그 사람의 턴에 마켓 skill 보다 앞에 설 수 있는 skill 이름의 키 — Product skill, 조직 skill, 그 사람이 든 Group 의 skill, 그 사람의
     * 개인 skill(켜짐·꺼짐 모두). 대화의 Universe 에 따라 실리는 Group 이 갈리므로 든 Group 모두를 센다.
     *
     * @param exceptPersonal 세지 않을 개인 skill 의 id — 마켓으로 옮겨 가는 그 skill. null 이면 모두 센다
     */
    @Transactional(readOnly = true)
    public Set<String> skillNameKeysSeenBy(String person, String exceptPersonal) {
        Set<String> keys = new HashSet<>();
        ProductSkills.ALL.forEach(p -> keys.add(CustomContextRules.nameKey(p.name())));
        if (!organizationOff(person)) {
            stored(Ownership.ORGANIZATION, Ownership.ORGANIZATION_KEY).stream()
                    .filter(s -> s.kind() == CustomContextKind.SKILL)
                    .forEach(s -> keys.add(CustomContextRules.nameKey(s.name())));
        }
        for (Long group : memberships.groupsOf(person)) {
            stored(Ownership.GROUP, String.valueOf(group)).stream().filter(s -> s.kind() == CustomContextKind.SKILL)
                    .forEach(s -> keys.add(CustomContextRules.nameKey(s.name())));
        }
        stored(Ownership.PERSON, person).stream().filter(s -> s.kind() == CustomContextKind.SKILL)
                .filter(s -> exceptPersonal == null || !exceptPersonal.equals(String.valueOf(s.id())))
                .forEach(s -> keys.add(CustomContextRules.nameKey(s.name())));
        return keys;
    }

    /** 그 사람의 개인 skill 하나 — 본문까지. 없거나 memory 면 빈 것이다. */
    @Transactional(readOnly = true)
    public Optional<CustomContextApi.Item> personalSkill(String owner, String itemId) {
        return personal(owner).stream().filter(i -> i.id().equals(itemId) && CustomContextKind.SKILL.name().equals(i.kind()))
                .findFirst();
    }

    private static List<Stored> on(List<Stored> all) {
        return all.stream().filter(Stored::on).toList();
    }

    private static List<TurnCustomContext.Item> of(List<Stored> all, CustomContextKind kind) {
        return all.stream().filter(s -> s.kind() == kind && s.body() != null && !s.body().isBlank())
                .map(s -> new TurnCustomContext.Item(s.name(), s.description(), s.body())).toList();
    }

    // ===== 읽기 =====

    /** 그 사람의 턴에 조직 항목이 실리지 않는가 — 든 Group 하나가 껐다. 사람이 없는 턴은 끌 Group 도 없다. */
    boolean organizationOff(String person) {
        return memberships.isOff(GroupFeature.ORGANIZATION_CONTEXT, person);
    }

    /** 개인 컨텍스트 설정이 켜져 있는가 — 배포에 하나라 사람의 역할도 Universe 도 보지 않는다. */
    public boolean personalEnabled() {
        return personalSetting.enabled();
    }

    /** @throws CustomContextRejected 설정이 꺼져 있다 — 실리지 않을 것을 등록하게 두지 않는다 */
    public void requirePersonalEnabled() {
        if (!personalEnabled()) {
            throw CustomContextRejected.conflict("customContext.personalContextOff",
                    "a System Admin turned personal memories and skills off in this deployment, so the item would not "
                            + "load; they turn them back on with the deployment setting personal-context-setting");
        }
    }

    @Transactional(readOnly = true)
    public List<CustomContextApi.Item> organization() {
        return stored(Ownership.ORGANIZATION, Ownership.ORGANIZATION_KEY).stream().map(CustomContexts::view).toList();
    }

    /** 그 Group 의 항목 — 켜진 것도 꺼진 것도. */
    @Transactional(readOnly = true)
    public List<CustomContextApi.Item> group(Long groupId) {
        return stored(Ownership.GROUP, String.valueOf(groupId)).stream().map(CustomContexts::view).toList();
    }

    /** 그 사람의 개인 항목 전부 — 실리지 않는 것까지. 무엇이 실리지 않는지는 {@link #notLoading} 이 말한다. */
    @Transactional(readOnly = true)
    public List<CustomContextApi.Item> personal(String owner) {
        return persons.held(owner).stream().map(Stored::of).map(CustomContexts::view).toList();
    }

    /**
     * 켜져 있는데 실리지 않는 개인 항목 — 실릴 자리가 Orchestrator 가 아닌 것({@code PLACEMENT}, 그 자리를 고르던 옛 화면에서 만든 줄)과,
     * 업그레이드가 새로 들인 Product skill 과 이름이 겹친 skill 이다(등록은 그 이름을 거절한다). 설정이 꺼져 있으면 비어 있다 — 그때는
     * 설정이 말한다.
     */
    @Transactional(readOnly = true)
    public List<CustomContextApi.NotLoading> notLoading(String owner) {
        return notLoading(owner, personalEnabled());
    }

    /** @param enabled 판정하는 대화에 개인 항목이 실리는가 */
    @Transactional(readOnly = true)
    public List<CustomContextApi.NotLoading> notLoading(String owner, boolean enabled) {
        if (!enabled) {
            return List.of();
        }
        List<CustomContextApi.NotLoading> out = new ArrayList<>();
        for (PersonContexts.Held h : persons.held(owner)) {
            PersonCustomContext r = h.row();
            if (!r.isOn()) {
                continue;
            }
            String missing = r.getKind() == CustomContextKind.SKILL && CustomContextRules.isProductSkillName(r.getTitle())
                    ? "PRODUCT_SKILL_NAME" : h.scope().reachesOrchestrator() ? null : "PLACEMENT";
            if (missing != null) {
                out.add(new CustomContextApi.NotLoading(String.valueOf(r.getId()), r.getTitle(), missing));
            }
        }
        return out;
    }

    List<Stored> stored(Ownership ownership, String ownerKey) {
        if (ownership == Ownership.PERSON) {
            return persons.loaded(ownerKey).stream().map(Stored::of).toList();
        }
        List<QuringCustomContext> rows = rows(ownership, ownerKey);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> bodies = texts.readMany(TEXT_TYPE,
                rows.stream().map(r -> String.valueOf(r.getItemId())).toList(), BODY);
        return rows.stream().map(r -> Stored.of(r, bodies.get(String.valueOf(r.getItemId())))).toList();
    }

    private List<QuringCustomContext> rows(Ownership ownership, String ownerKey) {
        return items.findByOwnershipAndOwnerKeyOrderByCreatedAtAscItemIdAsc(ownership, ownerKey).stream()
                .filter(r -> r.getKind() != CustomContextKind.UNREAD).toList();
    }

    QuringCustomContext require(Long itemId) {
        return items.findById(itemId).filter(r -> r.getKind() != CustomContextKind.UNREAD
                && r.getOwnership() != Ownership.UNREAD).orElseThrow(CustomContextRejected::notFound);
    }

    String body(Long itemId) {
        return texts.read(TEXT_TYPE, String.valueOf(itemId), BODY);
    }

    static CustomContextApi.Item view(Stored s) {
        return new CustomContextApi.Item(String.valueOf(s.id()), s.ownership().name(), s.kind().name(), s.name(),
                s.description(), s.body(), s.on(), epochMillis(s.updatedAt()), s.updatedBy(),
                s.ownership() == Ownership.GROUP ? s.ownerKey() : null);
    }

    // ===== 개인 항목 쓰기 =====

    /**
     * 사람 소유를 등록한다 — 켜진 채 태어나고, memory 면 같은 node 에 쓰던 memory 가 꺼진다(등록이 곧 적용이다). 개인 컨텍스트 설정이
     * 꺼져 있으면 거절한다.
     *
     * @return 등록한 항목과 꺼진 memory 의 이름
     */
    @Transactional
    public CustomContextApi.Registered createPerson(String actor, String owner, CustomContextKind kind, String name,
                                                    String description, String body) {
        requirePersonalEnabled();
        PersonContexts.Created created = persons.create(actor, owner, kind, name, description, body, now());
        Stored stored = Stored.of(created.item());
        changed(actor, stored, "create");
        return new CustomContextApi.Registered(view(stored), turnedOff(actor, created.turnedOff()));
    }

    /** @param name null 이면 이름을 그대로 둔다 */
    @Transactional
    public void editPerson(String actor, String owner, Long itemId, String name, String description, String body) {
        changed(actor, Stored.of(persons.edit(owner, itemId, name, description, body, now())), "edit");
    }

    /** @return 이 켜기로 꺼진 다른 memory 의 이름 */
    @Transactional
    public List<String> setPersonActive(String actor, String owner, Long itemId, boolean on) {
        List<PersonCustomContext> turnedOff = persons.turn(owner, itemId, on, now());
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                personTarget(itemId), null, on ? "on" : "off", null, null));
        return turnedOff(actor, turnedOff);
    }

    /**
     * 실릴 자리를 Orchestrator 로 바꾼다 — 등록과 같이 개인 컨텍스트 설정이 꺼져 있으면 거절한다.
     *
     * @return 이 옮기기로 꺼진 다른 memory 의 이름
     */
    @Transactional
    public List<String> loadPersonHere(String actor, String owner, Long itemId) {
        requirePersonalEnabled();
        List<PersonCustomContext> turnedOff = persons.loadHere(owner, itemId, now());
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                personTarget(itemId), null, "load-here", null, null));
        return turnedOff(actor, turnedOff);
    }

    // 다른 memory 가 자리를 대신해 꺼진 memory 도 저마다 끄기 한 줄을 남긴다. 돌려주는 것은 그 이름이다.
    private List<String> turnedOff(String actor, List<PersonCustomContext> rows) {
        rows.forEach(r -> audit.record(new AuditEntry(Instant.now(), null, null, actor,
                AuditEntry.Action.CUSTOM_CONTEXT_CHANGED, personTarget(r.getId()), null, "off", null, null)));
        return rows.stream().map(PersonCustomContext::getTitle).toList();
    }

    @Transactional
    public void deletePerson(String actor, String owner, Long itemId) {
        persons.delete(owner, itemId);
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                personTarget(itemId), null, "delete", null, null));
    }

    // ===== 승인된 조직·Group 변경 — CustomContextChanges 만 부른다 =====

    /** @param approver 이 변경으로 꺼지는 다른 memory 의 감사 줄에 적힐 사람 — 줄의 고친 사람은 신청한 {@code actor} 다 */
    QuringCustomContext createShared(String actor, String approver, Ownership ownership, String ownerKey,
                                       CustomContextKind kind, String name, String description, String body,
                                       boolean on) {
        LocalDateTime at = now();
        QuringCustomContext row = items.saveAndFlush(QuringCustomContext.builder()
                .ownership(ownership).ownerKey(ownerKey).kind(kind).name(name)
                .description(description).on(on).by(actor).at(at).build());
        texts.write(TEXT_TYPE, String.valueOf(row.getItemId()), BODY, body);
        turnOffOtherOrganizationMemories(row, actor, approver, at);
        return row;
    }

    /**
     * @param approver {@link #createShared} 와 같다
     * @return 신청할 때의 revision 그대로였으면 true — 아니면 아무것도 바꾸지 않았다
     */
    boolean applyShared(String actor, String approver, Long itemId, long revision, String name, String description,
                              String body, boolean on) {
        LocalDateTime at = now();
        if (items.applyAt(itemId, revision, name, description,
                on ? QuringCustomContext.ACTIVE : QuringCustomContext.DEACTIVE, actor, at) == 0) {
            return false;
        }
        texts.write(TEXT_TYPE, String.valueOf(itemId), BODY, body);
        turnOffOtherOrganizationMemories(require(itemId), actor, approver, at);
        return true;
    }

    boolean deleteShared(Long itemId, long revision) {
        String id = String.valueOf(itemId);
        if (items.deleteAt(itemId, revision) == 0) {
            return false;
        }
        texts.delete(TEXT_TYPE, id);
        return true;
    }

    // ===== 공통 =====

    boolean nameTaken(Ownership ownership, String ownerKey, String name, Long excludeId) {
        if (ownership == Ownership.PERSON) {
            return persons.nameTaken(ownerKey, name, excludeId);
        }
        String wanted = CustomContextRules.nameKey(name);
        return rows(ownership, ownerKey).stream()
                .filter(r -> excludeId == null || !excludeId.equals(r.getItemId()))
                .anyMatch(r -> wanted.equals(CustomContextRules.nameKey(r.getName())));
    }

    /** Group 을 지우면 그 Group 의 항목·본문이 함께 사라진다 — PENDING 신청은 {@link CustomContextChanges} 가 거둔다. */
    int groupDeleted(Long groupId) {
        List<QuringCustomContext> rows = items.findByOwnershipAndOwnerKeyOrderByCreatedAtAscItemIdAsc(Ownership.GROUP,
                String.valueOf(groupId));
        for (QuringCustomContext row : rows) {
            // 본문을 먼저 지운다 — 줄이 먼저 사라지면 본문을 찾을 키를 잃는다.
            texts.delete(TEXT_TYPE, String.valueOf(row.getItemId()));
            items.deleteAt(row.getItemId(), row.getRevision());
        }
        return rows.size();
    }

    /**
     * 조직·한 Group 에서 켜진 memory 는 하나다 — 그 항목은 모두 Orchestrator 한 자리에 실리므로 그 node 가 하나뿐이다. {@code chosen} 이 켜진
     * memory 면 다른 켜진 조직 memory 를 끈다. 켤 때만 부른다: 읽을 때 하나로 자르면 여럿을 켜 둔 상태의 지시가 말없이 빠진다.
     */
    private void turnOffOtherOrganizationMemories(QuringCustomContext chosen, String actor, String approver,
                                                  LocalDateTime at) {
        if (chosen.getKind() != CustomContextKind.MEMORY || !chosen.isOn()) {
            return;
        }
        for (QuringCustomContext other : rows(chosen.getOwnership(), chosen.getOwnerKey())) {
            if (!other.getItemId().equals(chosen.getItemId()) && other.getKind() == CustomContextKind.MEMORY
                    && other.isOn()) {
                other.turn(false, actor, at);
                items.saveAndFlush(other);
                audit.record(new AuditEntry(Instant.now(), null, null, approver,
                        AuditEntry.Action.CUSTOM_CONTEXT_CHANGED, new CustomContextChanges.Owner(other.getOwnership(),
                        other.getOwnerKey()).target() + ":" + other.getItemId(), null, "off", null, null));
            }
        }
    }

    /** 계정을 지우면 그 사람의 사람 소유 줄·본문·commit 이 함께 사라진다 — 실리지 않는 줄까지. */
    @Override
    @Transactional
    public void accountDeleted(String userId) {
        commits.purge(userId);
        int removed = persons.purge(userId);
        if (removed > 0) {
            log.info("계정 삭제에 따른 개인 memory·skill 정리: userId={}, 건수={}", userId, removed);
        }
    }

    private void changed(String actor, Stored item, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED,
                item.ownership() == Ownership.PERSON ? personTarget(item.id())
                        : "custom-context:" + item.ownership().auditName() + ":" + item.id(), null, what, null, null));
    }

    static String personTarget(Long itemId) {
        return "custom-context:" + Ownership.PERSON.auditName() + ":" + itemId;
    }

    static String target(Long organizationItemId) {
        return "custom-context:" + Ownership.ORGANIZATION.auditName() + ":" + organizationItemId;
    }

    LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    static Long epochMillis(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
