package com.daquv.quviagent.customcontext;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 화면의 Memory·Skill 문이 쓰는 판정과 감사 — 화면의 컨트롤러와 대화의 공유 자원 도구가 같은 이 서비스를 부른다. 쓸 수 있는 계정인지,
 * 거절을 어느 대상으로 감사에 남기는지, 다른 사람의 개인 항목을 여는 사람의 조건, 가져오기의 System Admin 문, 개인 commit 의 감사가 여기
 * 한 곳에 있다.
 *
 * <p>⛔ 자기 것의 메서드에는 소유자 인자가 없다 — 소유자는 행위자다.
 */
@Service
public class CustomContextAdmin {

    private final Accounts accounts;
    private final CustomContexts contexts;
    private final PersonalContextCommits commits;
    private final CustomContextImport imports;
    private final AuditLog audit;

    CustomContextAdmin(Accounts accounts, CustomContexts contexts, PersonalContextCommits commits,
                       CustomContextImport imports, AuditLog audit) {
        this.accounts = accounts;
        this.contexts = contexts;
        this.commits = commits;
        this.imports = imports;
        this.audit = audit;
    }

    /** 쓸 수 있는 계정이면 일을 한다. 거절은 그 대상으로 감사에 남긴다 — 본문·적용 조건은 싣지 않는다. */
    public <T> T as(String actor, String target, Function<Account, T> work) {
        try {
            Account me = accounts.usable(actor).orElseThrow(
                    () -> CustomContextRejected.forbidden("the account is not usable"));
            return work.apply(me);
        } catch (CustomContextRejected e) {
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_REFUSED,
                    target, null, e.code(), null, null));
            throw e;
        }
    }

    /**
     * 다른 사람의 개인 항목을 여는 사람 — 그 사람과 Universe 하나라도 함께 닿는 Universe Admin. 자기를 지목하면 거절한다: 자기 것은 자기
     * 자리에서 고치고, 열어 두면 한 사람에게 같은 대상의 쓰기 자리가 둘이 된다. 찾은 계정의 id 를 돌려준다.
     */
    public String requireOtherPerson(Account me, String userId) {
        if (!me.roles().contains(Role.UNIVERSE_ADMIN) || me.universeIds().isEmpty()) {
            throw CustomContextRejected.forbidden("only a Universe Admin of the person's Universe opens their items");
        }
        Account owner = accounts.usable(userId).orElseThrow(() -> new CustomContextRejected(
                "customContext.personNotFound", 404, "no usable account has this id"));
        if (owner.userId().equals(me.userId())) {
            throw CustomContextRejected.invalid("customContext.ownItems",
                    "these are your own memories and skills — edit them from your own screen");
        }
        if (owner.universeIds().stream().noneMatch(me::reaches)) {
            throw CustomContextRejected.forbidden("the person is in another Universe");
        }
        return owner.userId();
    }

    public boolean opensOthers(String actor) {
        return accounts.usable(actor).map(a -> a.roles().contains(Role.UNIVERSE_ADMIN) && !a.universeIds().isEmpty())
                .orElse(false);
    }

    /** Universe Admin 인데 닿는 Universe 가 없다 — {@link #opensOthers} 가 거짓인 까닭이 역할이 아니다. */
    public boolean adminWithoutUniverse(String actor) {
        return accounts.usable(actor).map(a -> a.roles().contains(Role.UNIVERSE_ADMIN) && a.universeIds().isEmpty())
                .orElse(false);
    }

    public boolean importsFiles(String actor) {
        return accounts.usable(actor).map(a -> a.roles().contains(Role.SYSTEM_ADMIN)).orElse(false);
    }

    public CustomContextApi.PersonItems personItems(String actor, String userId) {
        return as(actor, "custom-context:person", me -> {
            String owner = requireOtherPerson(me, userId);
            return new CustomContextApi.PersonItems(owner, contexts.personalEnabled(), contexts.personal(owner),
                    contexts.notLoading(owner));
        });
    }

    public CustomContextApi.Registered createFor(String actor, String userId, CustomContextApi.ItemInput in) {
        return as(actor, "custom-context:person", me -> contexts.createPerson(actor, requireOtherPerson(me, userId),
                CustomContextChanges.parse(CustomContextKind.class, in.kind(), "kind"), in.name(), in.description(),
                in.body()));
    }

    public CustomContextApi.Item editFor(String actor, String userId, String id, CustomContextApi.ContentInput in) {
        return as(actor, "custom-context:person:" + id, me -> {
            String owner = requireOtherPerson(me, userId);
            contexts.editPerson(actor, owner, CustomContextChanges.parseId(id), in.name(), in.description(), in.body());
            return item(owner, id);
        });
    }

    public List<String> activeFor(String actor, String userId, String id, boolean on) {
        return as(actor, "custom-context:person:" + id, me -> contexts.setPersonActive(actor,
                requireOtherPerson(me, userId), CustomContextChanges.parseId(id), on));
    }

    public List<String> loadHereFor(String actor, String userId, String id) {
        return as(actor, "custom-context:person:" + id, me -> contexts.loadPersonHere(actor,
                requireOtherPerson(me, userId), CustomContextChanges.parseId(id)));
    }

    public void deleteFor(String actor, String userId, String id) {
        as(actor, "custom-context:person:" + id, me -> {
            contexts.deletePerson(actor, requireOtherPerson(me, userId), CustomContextChanges.parseId(id));
            return null;
        });
    }

    /**
     * Orchestrator 가 카드 승인 뒤 다른 사람의 항목을 고친다 — 바로 전에 그 주인의 commit 을 같은 트랜잭션에서 찍는다. 거절되면 commit 도 남지
     * 않는다. 화면에서 사람이 고치는 길은 {@link #editFor} 이고 commit 을 찍지 않는다.
     */
    @Transactional
    public CustomContextApi.Item editForByAgent(String actor, String userId, String id,
                                                CustomContextApi.ContentInput in) {
        return as(actor, "custom-context:person:" + id, me -> {
            String owner = requireOtherPerson(me, userId);
            Optional<CustomContextApi.Commit> taken = commits.commit(owner,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.editPerson(actor, owner, CustomContextChanges.parseId(id), in.name(), in.description(), in.body());
            taken.ifPresent(c -> changed(actor, "custom-context-commit:" + c.id(), "commit"));
            return item(owner, id);
        });
    }

    /** {@link #editForByAgent} 과 같이 바로 전에 그 주인의 commit 을 찍고 지운다. */
    @Transactional
    public void deleteForByAgent(String actor, String userId, String id) {
        as(actor, "custom-context:person:" + id, me -> {
            String owner = requireOtherPerson(me, userId);
            Optional<CustomContextApi.Commit> taken = commits.commit(owner,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.deletePerson(actor, owner, CustomContextChanges.parseId(id));
            taken.ifPresent(c -> changed(actor, "custom-context-commit:" + c.id(), "commit"));
            return null;
        });
    }

    public Optional<CustomContextApi.Commit> commit(String actor) {
        return as(actor, "custom-context-commit", me -> {
            Optional<CustomContextApi.Commit> taken = commits.commit(actor, PersonalContextCommits.Trigger.MANUAL);
            taken.ifPresent(c -> changed(actor, "custom-context-commit:" + c.id(), "commit"));
            return taken;
        });
    }

    public Optional<CustomContextApi.Commit> restore(String actor, String commitId) {
        return as(actor, "custom-context-commit:" + commitId, me -> {
            Optional<CustomContextApi.Commit> result = commits.restore(actor, CustomContextChanges.parseId(commitId));
            changed(actor, "custom-context-commit:" + commitId, "restore");
            return result;
        });
    }

    public CustomContextApi.ImportResult runImport(String actor, JsonNode file, Long universeId) {
        return as(actor, "custom-context-import", me -> {
            if (!me.roles().contains(Role.SYSTEM_ADMIN)) {
                throw CustomContextRejected.forbidden("only a System Admin imports a data agent deployment's version export");
            }
            return imports.run(actor, file, universeId);
        });
    }

    public CustomContextApi.Registered createOwn(String actor, CustomContextApi.ItemInput in) {
        return as(actor, "custom-context:person", me -> contexts.createPerson(actor, actor,
                CustomContextChanges.parse(CustomContextKind.class, in.kind(), "kind"), in.name(), in.description(),
                in.body()));
    }

    // 자기 자리는 이름을 바꾸지 않는다 — 이름은 발동 판정의 열쇠라, 바꾸는 자리는 다른 사람의 것을 고치는 관리 화면뿐이다.
    public CustomContextApi.Item editOwn(String actor, String id, String description, String body) {
        return as(actor, "custom-context:person:" + id, me -> {
            contexts.editPerson(actor, actor, CustomContextChanges.parseId(id), null, description, body);
            return item(actor, id);
        });
    }

    public List<String> activeOwn(String actor, String id, boolean on) {
        return as(actor, "custom-context:person:" + id,
                me -> contexts.setPersonActive(actor, actor, CustomContextChanges.parseId(id), on));
    }

    public void deleteOwn(String actor, String id) {
        as(actor, "custom-context:person:" + id, me -> {
            contexts.deletePerson(actor, actor, CustomContextChanges.parseId(id));
            return null;
        });
    }

    public List<String> loadHereOwn(String actor, String id) {
        return as(actor, "custom-context:person:" + id,
                me -> contexts.loadPersonHere(actor, actor, CustomContextChanges.parseId(id)));
    }

    /**
     * 카드 승인 뒤 그 턴을 연 사람 자신의 항목을 고친다 — 바로 전에 commit 을 같은 트랜잭션에서 찍는다. 꺼진 항목과 실리지 않는 항목에도
     * 닿는다: {@link OrchestratorContextEdits#editOwn} 은 그 턴이 보는 항목에만 닿는다.
     *
     * @param name null 이면 이름을 그대로 둔다
     */
    @Transactional
    public CustomContextApi.Item editOwnByAgent(String actor, String id, String name, String description, String body) {
        return as(actor, "custom-context:person:" + id, me -> {
            Optional<CustomContextApi.Commit> taken = commits.commit(actor,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.editPerson(actor, actor, CustomContextChanges.parseId(id), name, description, body);
            taken.ifPresent(c -> changed(actor, "custom-context-commit:" + c.id(), "commit"));
            return item(actor, id);
        });
    }

    /** {@link #editOwnByAgent} 과 같이 바로 전에 commit 을 찍고 지운다. */
    @Transactional
    public void deleteOwnByAgent(String actor, String id) {
        as(actor, "custom-context:person:" + id, me -> {
            Optional<CustomContextApi.Commit> taken = commits.commit(actor,
                    PersonalContextCommits.Trigger.BEFORE_AGENT_EDIT);
            contexts.deletePerson(actor, actor, CustomContextChanges.parseId(id));
            taken.ifPresent(c -> changed(actor, "custom-context-commit:" + c.id(), "commit"));
            return null;
        });
    }

    public List<CustomContextApi.Commit> commitLog(String actor) {
        return as(actor, "custom-context-commit", me -> commits.log(actor));
    }

    public boolean usable(String actor) {
        return accounts.usable(actor).isPresent();
    }

    public CustomContextApi.Item item(String owner, String id) {
        return contexts.personal(owner).stream().filter(i -> i.id().equals(String.valueOf(
                CustomContextChanges.parseId(id)))).findFirst().orElseThrow(CustomContextRejected::notFound);
    }

    private void changed(String actor, String target, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_CONTEXT_CHANGED, target,
                null, what, null, null));
    }
}
