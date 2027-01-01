package com.daquv.quviagent.customcontext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Orchestrator 의 memory·skill 을 읽고 쓰는 문. 누가 무엇을 보고 고치는지는 여기 한 곳이 가른다: 조직 항목은 모두가 읽고 바꾸는 것은
 * Approval Request 로만, Group 항목은 그 Group 의 구성원과 공유 항목을 다루는 사람이 읽고 바꾸는 것은 같은 Approval Request 로만, 자기
 * 개인 항목은 자기가, 다른 사람의 개인 항목은 그 사람과 Universe 를 함께 닿는 Universe Admin 이 — 자기를 지목하면 거절한다(자기 것은
 * 자기 자리에서 고친다). 거절은 모두 감사에 한 줄 남는다.
 *
 * <p>⛔ 자기 것의 문에는 소유자 인자가 없다 — 소유자는 인증된 사람이다.
 */
@RestController
class CustomContextController {

    private static final String MINE = "/api/custom-context";
    private static final String PEOPLE = "/api/admin/custom-context/people/{userId}";

    private final ObjectProvider<IdentityVerifier> identity;
    private final Accounts accounts;
    private final Permissions permissions;
    private final CustomContexts contexts;
    private final CustomContextChanges changes;
    private final PersonalContextCommits commits;
    private final CustomContextAdmin admin;
    private final Groups groups;
    private final Memberships memberships;

    CustomContextController(ObjectProvider<IdentityVerifier> identity, Accounts accounts, Permissions permissions,
                            CustomContexts contexts, CustomContextChanges changes, PersonalContextCommits commits,
                            CustomContextAdmin admin, Groups groups, Memberships memberships) {
        this.groups = groups;
        this.memberships = memberships;
        this.identity = identity;
        this.accounts = accounts;
        this.permissions = permissions;
        this.contexts = contexts;
        this.changes = changes;
        this.commits = commits;
        this.admin = admin;
    }

    // ===== 내 것 =====

    /** {@code universeId} 는 대화가 선 Universe — 닿지 않는 Universe 면 실리는 것이 없다. */
    @GetMapping(MINE)
    ResponseEntity<?> overview(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @RequestParam(value = "universeId", required = false) Long universeId) {
        return as(auth, "custom-context", me -> {
            String id = me.userId();
            // 닿지 않는 Universe 의 대화는 턴을 받지 않는다 — 실리는 것이 없다.
            boolean enabled = contexts.personalEnabled();
            boolean loads = enabled && (universeId == null || me.reaches(universeId));
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new CustomContextApi.Overview(
                    enabled, loads, permissions.holds(id, CustomContextPermissions.SHARED_CONTEXT_WRITE),
                    permissions.holds(id, CustomContextPermissions.SHARED_CONTEXT_APPROVE),
                    changes.showsOrganization(id) ? contexts.organization() : List.of(),
                    contexts.personal(id), changes.visible(id, null), contexts.notLoading(id, loads), groupItems(id)));
        });
    }

    // ACC-C16 row 2a — Group 의 항목은 그 Group 의 구성원과 공유 항목을 쓰거나 결정하는 사람이 읽는다.
    private List<CustomContextApi.GroupItems> groupItems(String person) {
        Map<Long, String> names = groups.liveNames();
        Set<Long> shown = changes.mayReadAll(person) ? names.keySet() : new TreeSet<>(memberships.groupsOf(person));
        List<CustomContextApi.GroupItems> out = new ArrayList<>();
        names.forEach((id, name) -> {
            if (shown.contains(id)) {
                out.add(new CustomContextApi.GroupItems(String.valueOf(id), name, contexts.group(id)));
            }
        });
        return out;
    }

    @PostMapping(path = MINE + "/personal", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody CustomContextApi.ItemInput body) {
        return own(auth, "custom-context:person", me -> ResponseEntity.ok(admin.createOwn(me.userId(), body)));
    }

    @PostMapping(path = MINE + "/personal/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> edit(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody CustomContextApi.ContentInput body) {
        return own(auth, "custom-context:person:" + id,
                me -> ResponseEntity.ok(admin.editOwn(me.userId(), id, body.description(), body.body())));
    }

    @PostMapping(path = MINE + "/personal/{id}/active", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> active(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody CustomContextApi.ActiveInput body) {
        return own(auth, "custom-context:person:" + id, me -> ResponseEntity.ok(new CustomContextApi.ActiveResult(
                admin.activeOwn(me.userId(), id, Boolean.TRUE.equals(body.on())))));
    }

    /** 실릴 자리가 이 서버의 턴이 아닌 항목을 이 서버의 턴에 싣는다. */
    @PostMapping(MINE + "/personal/{id}/load-here")
    ResponseEntity<?> loadHere(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id) {
        return own(auth, "custom-context:person:" + id, me -> ResponseEntity.ok(
                new CustomContextApi.ActiveResult(admin.loadHereOwn(me.userId(), id))));
    }

    @PostMapping(MINE + "/personal/{id}/delete")
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        return own(auth, "custom-context:person:" + id, me -> {
            admin.deleteOwn(me.userId(), id);
            return ResponseEntity.noContent().build();
        });
    }

    @GetMapping(MINE + "/personal/commits")
    ResponseEntity<?> commitLog(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return as(auth, "custom-context-commit", me -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new CustomContextApi.CommitList(commits.log(me.userId()))));
    }

    @PostMapping(MINE + "/personal/commits")
    ResponseEntity<?> commit(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return own(auth, "custom-context-commit", me ->
                ResponseEntity.ok(new CustomContextApi.CommitResult(admin.commit(me.userId()).orElse(null))));
    }

    @PostMapping(MINE + "/personal/commits/{commitId}/restore")
    ResponseEntity<?> restore(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("commitId") String commitId) {
        return own(auth, "custom-context-commit:" + commitId, me ->
                ResponseEntity.ok(new CustomContextApi.CommitResult(admin.restore(me.userId(), commitId).orElse(null))));
    }

    // ===== 조직 — Approval Request =====

    @PostMapping(path = MINE + "/organization/changes", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> request(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @RequestBody CustomContextApi.ChangeInput body) {
        String owner = body.groupId() == null ? "custom-context:organization" : "custom-context:group";
        String target = body.itemId() == null ? owner : owner + ":" + body.itemId();
        return as(auth, target, me -> ResponseEntity.ok(changes.request(me.userId(), body)));
    }

    @GetMapping(MINE + "/organization/changes")
    ResponseEntity<?> changeList(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestParam(value = "state", required = false) String state) {
        return as(auth, "custom-context-change", me -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new CustomContextApi.ChangeList(changes.visible(me.userId(), state))));
    }

    @PostMapping(MINE + "/organization/changes/{id}/approve")
    ResponseEntity<?> approve(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        return as(auth, "custom-context-change:" + id,
                me -> ResponseEntity.ok(changes.approve(me.userId(), CustomContextChanges.parseId(id))));
    }

    @PostMapping(MINE + "/organization/changes/{id}/decline")
    ResponseEntity<?> decline(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        return as(auth, "custom-context-change:" + id,
                me -> ResponseEntity.ok(changes.decline(me.userId(), CustomContextChanges.parseId(id))));
    }

    @PostMapping(MINE + "/organization/changes/{id}/cancel")
    ResponseEntity<?> cancel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        return as(auth, "custom-context-change:" + id,
                me -> ResponseEntity.ok(changes.cancel(me.userId(), CustomContextChanges.parseId(id))));
    }

    // ===== 다른 사람의 것 — 그 사람 Universe 의 Universe Admin =====

    @GetMapping(PEOPLE)
    ResponseEntity<?> person(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("userId") String userId) {
        // 여는 자리에서 거절한다 — 열어 주면 쓰기 단추가 다 그려지고 누를 때마다 거절된다.
        return own(auth, "custom-context:person", me -> ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(admin.personItems(me.userId(), userId)));
    }

    @PostMapping(path = PEOPLE, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> createFor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("userId") String userId, @RequestBody CustomContextApi.ItemInput body) {
        return own(auth, "custom-context:person", me -> ResponseEntity.ok(admin.createFor(me.userId(), userId, body)));
    }

    @PostMapping(path = PEOPLE + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> editFor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("userId") String userId, @PathVariable("id") String id,
                              @RequestBody CustomContextApi.ContentInput body) {
        return own(auth, "custom-context:person:" + id,
                me -> ResponseEntity.ok(admin.editFor(me.userId(), userId, id, body)));
    }

    @PostMapping(path = PEOPLE + "/{id}/active", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> activeFor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("userId") String userId, @PathVariable("id") String id,
                                @RequestBody CustomContextApi.ActiveInput body) {
        return own(auth, "custom-context:person:" + id, me -> ResponseEntity.ok(new CustomContextApi.ActiveResult(
                admin.activeFor(me.userId(), userId, id, Boolean.TRUE.equals(body.on())))));
    }

    @PostMapping(PEOPLE + "/{id}/load-here")
    ResponseEntity<?> loadHereFor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("userId") String userId, @PathVariable("id") String id) {
        return own(auth, "custom-context:person:" + id, me -> ResponseEntity.ok(
                new CustomContextApi.ActiveResult(admin.loadHereFor(me.userId(), userId, id))));
    }

    @PostMapping(PEOPLE + "/{id}/delete")
    ResponseEntity<?> deleteFor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("userId") String userId, @PathVariable("id") String id) {
        return own(auth, "custom-context:person:" + id, me -> {
            admin.deleteFor(me.userId(), userId, id);
            return ResponseEntity.noContent().build();
        });
    }

    // ===== 가져오기 — System Admin =====

    /**
     * {@code universeId} 는 version export 가 나온 Universe — 파일이 적지 않으면 여기서 받는다. universe 소유 항목은 그 Universe 를 위해 만든
     * Group 의 것으로 들어온다(ACC-C17).
     */
    @PostMapping(path = "/api/admin/custom-context/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> importFile(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestParam(value = "universeId", required = false) Long universeId,
                                 @RequestBody JsonNode file) {
        return own(auth, "custom-context-import",
                me -> ResponseEntity.ok(admin.runImport(me.userId(), file, universeId)));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "customContext.invalidValue", "body is not valid JSON of the expected shape");
    }

    // ===== 공통 =====

    /** 신원을 확인하고 일을 한다 — 쓸 수 있는 계정인지와 거절의 감사는 {@link CustomContextAdmin} 가 한다. */
    private ResponseEntity<?> as(String auth, String target, Work work) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        try {
            return admin.as(person.get().userId(), target, work::run);
        } catch (CustomContextRejected e) {
            return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
        }
    }

    /** 신원만 확인한다 — 쓸 수 있는 계정인지와 거절의 감사는 부르는 {@link CustomContextAdmin} 메서드가 한다. */
    private ResponseEntity<?> own(String auth, String target, Work work) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        try {
            return work.run(accounts.usable(person.get().userId()).orElseThrow(
                    () -> CustomContextRejected.forbidden("the account is not usable")));
        } catch (CustomContextRejected e) {
            return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
        }
    }

    @FunctionalInterface
    private interface Work {
        ResponseEntity<?> run(Account me);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
