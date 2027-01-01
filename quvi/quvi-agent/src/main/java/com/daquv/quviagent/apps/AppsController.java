package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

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
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.AppsApi.AppBundle;
import com.daquv.quviagent.contract.AppsApi.AppList;
import com.daquv.quviagent.contract.AppsApi.AppShare;
import com.daquv.quviagent.contract.AppsApi.AppShareRequest;
import com.daquv.quviagent.contract.AppsApi.ShareGroupList;
import com.daquv.quviagent.contract.AppsApi.AppSummary;
import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 계약 {@code web-agent/app-*} 의 면 — 앱 목록·만들기·고치기·지우기와, {@code quring-web} 이 서버 간으로 부르는 번들 읽기.
 *
 * <p>번들 읽기({@code GET /api/app-bundles/{hash}})는 해시가 유일한 접근 검사라 신원을 받지 않고 받아서도 안 된다 — 번들에는 사람별
 * 값이 없다. 나머지는 {@link IdentityVerifier} 가 검증한 사람이 있어야 하고, 검증기 빈이 없는 배포에서는 모두 401 이다(닫힌 채로
 * 실패한다). 주인 없는 앱은 그 {@code needs} 가 가리키는 사람 모두에게 보이므로 만들기·고치기·지우기는 공유 게시다 — 권한
 * {@link AppPermissions#APP_PUBLISH} 을 가진 사람만 한다. 사람이 가진 앱은 주인과 운영자만 고치고 지우며(게시 권한은 상관없다),
 * 공유·복사는 {@link AppSharing} 의 규칙을 따른다.
 */
@RestController
class AppsController {

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    private final ObjectProvider<IdentityVerifier> identity;
    private final AppAdmin admin;
    private final AppStore store;
    private final AppSharing sharing;
    private final AppManifests manifests;
    private final ObjectProvider<PickedApps> picked;
    private final AppPicks picks;
    private final AppMarks marks;

    AppsController(ObjectProvider<IdentityVerifier> identity, AppAdmin admin, AppStore store, AppSharing sharing,
                   AppManifests manifests, ObjectProvider<PickedApps> picked, AppPicks picks, AppMarks marks) {
        this.identity = identity;
        this.admin = admin;
        this.store = store;
        this.sharing = sharing;
        this.manifests = manifests;
        this.picked = picked;
        this.picks = picks;
        this.marks = marks;
    }

    @GetMapping("/api/apps")
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        List<AppSummary> items = new ArrayList<>(store.shownTo(person.get()).stream()
                .map(shown -> summary(shown.app(), shown.app().ownerUserId() == null ? null : shown.writable(),
                        shown.byRole())).toList());
        // 마켓에서 고른 앱은 그 별칭으로 선다.
        for (AppPicks.Listed pick : picks.shownTo(person.get().userId(), items.stream().map(AppSummary::id).toList())) {
            items.add(pickSummary(pick));
        }
        return ResponseEntity.ok(new AppList(items));
    }

    @PostMapping(path = "/api/apps", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody JsonNode raw) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(summary(admin.create(person.get().userId(), raw), null));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/apps/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> update(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody JsonNode raw) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            AppStore.View view = admin.replace(person.get().userId(), id, raw);
            return ResponseEntity.ok(summary(view, view.ownerUserId() == null ? null : true));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping("/api/apps/{id}/delete")
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            admin.delete(person.get().userId(), id);
            return ResponseEntity.noContent().build();
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/apps/{id}/share", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> share(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody AppShareRequest body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || body.visibility() == null) {
            return invalid("visibility is required");
        }
        return shared(person.get(), id, body.visibility(), body.sharedWith(), body.sharedWithGroups());
    }

    @PostMapping("/api/apps/{id}/unshare")
    ResponseEntity<?> unshare(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return shared(person.get(), id, AppVisibility.PERSONAL.name(), List.of(), List.of());
    }

    /** 이 사람이 {@code GROUPS} 로 고를 수 있는 Group. */
    @GetMapping("/api/apps/share-groups")
    ResponseEntity<?> shareGroups(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(new ShareGroupList(admin.shareGroups(person.get().userId())));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    /** 받는 사람과 Group 목록 — 고칠 수 있는 사람에게만이고, 그 밖에는 없는 앱처럼 404 다. */
    @GetMapping("/api/apps/{id}/share")
    ResponseEntity<?> shareOf(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return sharing.sharingOf(person.get().userId(), id).<ResponseEntity<?>>map(s -> ResponseEntity
                .ok(new AppShare(s.app().visibility().name(), s.userIds(),
                        s.groupIds().stream().map(String::valueOf).toList()))).orElseGet(AppsController::notFound);
    }

    @PostMapping("/api/apps/{id}/copy")
    ResponseEntity<?> copy(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(summary(admin.copy(person.get().userId(), id), true));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    /**
     * 사람이 앱 화면을 열었다 — 그 사람이 마지막으로 연 때가 지금이 되고, 마켓에서 고른 앱이면 그 사람의 사용으로도
     * 센다(하루 한 번). 열린 것을 막지 않으므로 늘 204 다.
     */
    @PostMapping("/api/apps/{id}/opens")
    ResponseEntity<?> opened(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (AppManifest.ID.matcher(id).matches()) {
            PickedApps market = picked.getIfAvailable();
            if (market != null) {
                market.opened(person.get().userId(), id);
            }
            marks.opened(person.get(), id);
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/app-bundles/{hash}")
    ResponseEntity<?> bundle(@PathVariable("hash") String hash) {
        Optional<Map<String, String>> files = HASH.matcher(hash).matches() ? store.bundleFiles(hash) : Optional.empty();
        if (files.isEmpty()) {
            return notFound();
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "public, max-age=31536000, immutable")
                .body(new AppBundle(hash, files.get()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON of the expected shape");
    }

    private ResponseEntity<?> shared(PersonKey person, String id, String visibility, List<String> userIds,
                                    List<String> groupIds) {
        try {
            return ResponseEntity.ok(summary(admin.share(person.userId(), id, visibility, userIds, groupIds).app(), true));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    private static ResponseEntity<ErrorEnvelope> refused(AppAdmin.Refused e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private AppSummary summary(AppStore.View view, Boolean editable) {
        return summary(view, editable, false);
    }

    // 목록이 앱마다 manifest 를 읽는다 — 읽지 못한 앱은 아무 도구도 부르지 못하는 것으로 선다.
    private AppSummary summary(AppStore.View view, Boolean editable, boolean byRole) {
        Map<String, List<String>> tools;
        List<String> dataEndpoints;
        AppVoice voice;
        try {
            Optional<AppManifest> manifest = manifests.of(view.bundleHash());
            tools = manifest.map(AppManifest::tools).orElse(Map.of());
            dataEndpoints = manifest.map(AppManifest::dataEndpoints).orElse(List.of());
            voice = manifest.map(AppManifest::voice).orElse(null);
        } catch (RuntimeException e) {
            tools = Map.of();
            dataEndpoints = List.of();
            voice = null;
        }
        return new AppSummary(view.id(), view.name(), view.icon(), view.rail(), view.bundleHash(),
                tools.isEmpty() ? null : tools, dataEndpoints.isEmpty() ? null : dataEndpoints, view.ownerUserId(),
                view.visibility() == null ? null : view.visibility().name(), view.ownerUserId() == null ? null : editable,
                byRole ? true : null,
                AppTimes.seconds(view.updatedAt()), voice);
    }

    private static AppSummary pickSummary(AppPicks.Listed pick) {
        AppManifest m = pick.manifest();
        return new AppSummary(pick.pick().alias(), m.name(), m.icon(), m.rail(), pick.pick().bundleHash(),
                m.tools().isEmpty() ? null : m.tools(), m.dataEndpoints().isEmpty() ? null : m.dataEndpoints(), null, null,
                null, null, null, m.voice());
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON).body(envelope("auth.required", "identity token required"));
    }

    private static ResponseEntity<ErrorEnvelope> notFound() {
        return error(HttpStatus.NOT_FOUND, "app.notFound", "no such app or bundle");
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "app.invalidValue", message);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(envelope(code, message));
    }

    private static ErrorEnvelope envelope(String code, String message) {
        return new ErrorEnvelope(code, message, null, null);
    }
}
