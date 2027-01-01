package com.daquv.quviagent.apps;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.contract.AppsApi.AppInput;
import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 앱 화면의 쓰기 — 조직 앱을 올리고 고치고 지우기, 사람이 가진 앱의 공유·복사·삭제, 앱 칸의 핀·별·폴더. 앱 화면의 컨트롤러와 대화의 앱 도구가 같은 이
 * 서비스를 부른다. 누가 무엇을 하는지(게시 권한·주인·운영자)와 감사가 여기 한 곳에 있다.
 *
 * <p>계약: 던지는 것은 {@link Refused} 뿐이고 {@code status}·{@code code} 가 컨트롤러의 응답이 된다.
 */
@Service
public class AppAdmin {

    /** 받지 않은 쓰기 — {@code message} 는 사람에게 그대로 나간다. 아무것도 남지 않았다. */
    public static final class Refused extends RuntimeException {
        private final int status;
        private final String code;

        Refused(int status, String code, String message) {
            super(message, null, false, false);
            this.status = status;
            this.code = code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    /**
     * 앱 한 줄 — 읽는 쪽이 보는 것. {@code writable} 은 사람이 가진 앱에만 있다. {@code byRole} 은 공유받지 않았고 운영자라서만 읽는
     * 앱에만, {@code hidden} 은 공유받았고 이 사람이 자기 목록에서 숨긴 앱에만 true 로 있다.
     */
    public record Row(String id, String name, String visibility, String ownerUserId, Boolean writable,
                      String bundleHash, String icon, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean byRole,
                      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean hidden) {
    }

    /** 한 사람의 앱 칸 — 핀·별·숨긴 앱·폴더. */
    public record Mine(String starred, List<String> pinned, List<String> hidden, List<AppFolder> folders) {
    }

    /** 한 앱을 읽는 지정 대상 — {@code users} 는 USERS 일 때만, {@code groups} 는 GROUPS 일 때만 차 있다. */
    public record Shared(List<String> users, List<String> groups) {
    }

    private static final int RETRIES = 3;

    private final Permissions permissions;
    private final AppStore store;
    private final AppSharing sharing;
    private final AppUploads uploads;
    private final AppManifests manifests;
    private final AppMarks marks;
    private final AppStars stars;
    private final AppReportVersions versions;
    private final ObjectProvider<PickedApps> picked;
    private final AuditLog audit;
    private final Accounts accounts;

    AppAdmin(Accounts accounts, Permissions permissions, AppStore store, AppSharing sharing, AppUploads uploads,
             AppManifests manifests, AppMarks marks,
             AppStars stars, AppReportVersions versions, ObjectProvider<PickedApps> picked, AuditLog audit) {
        this.permissions = permissions;
        this.store = store;
        this.sharing = sharing;
        this.uploads = uploads;
        this.manifests = manifests;
        this.marks = marks;
        this.stars = stars;
        this.versions = versions;
        this.picked = picked;
        this.audit = audit;
        this.accounts = accounts;
    }

    public boolean usable(String actor) {
        return accounts.usable(actor).isPresent();
    }

    public boolean mayPublish(String actor) {
        return permissions.admit(actor, AppPermissions.APP_PUBLISH);
    }

    public Mine mine(String actor) {
        PersonKey person = new PersonKey(actor);
        List<String> hidden = marks.of(person).stream().filter(QuringAppMark::isHidden).map(QuringAppMark::getAppId).toList();
        return new Mine(stars.of(person).orElse(null), marks.pinned(person), hidden, marks.foldersOf(person));
    }

    /** 지정 대상 — 고칠 수 있는 사람에게만이고, 그 밖에는 없는 앱처럼 거절한다. */
    public Shared sharedWith(String actor, String id) {
        AppSharing.Sharing now = sharing.sharingOf(actor, id).orElseThrow(AppAdmin::notFound);
        return new Shared(now.userIds(), now.groupIds().stream().map(String::valueOf).toList());
    }

    /** 이 사람이 {@code GROUPS} 로 고를 수 있는 Group — 운영자는 모든 Group, 그 밖의 사람은 자기가 구성원인 Group. */
    List<AppsApi.ShareGroup> shareGroups(String actor) {
        Account caller = accounts.usable(actor)
                .orElseThrow(() -> new Refused(403, "auth.forbidden", "this account cannot share now"));
        return sharing.pickableGroups(caller).entrySet().stream()
                .map(e -> new AppsApi.ShareGroup(String.valueOf(e.getKey()), e.getValue())).toList();
    }

    /** {@link #shareGroups} 의 id → 이름. 여기 없는 id 는 이 사람이 고를 수 없는 Group 이다. */
    public Map<String, String> groupNames(String actor) {
        return shareGroups(actor).stream().collect(Collectors.toMap(AppsApi.ShareGroup::id, AppsApi.ShareGroup::name));
    }

    /** 쓸 수 있는 계정의 id → 이름. */
    public Map<String, String> peopleNames() {
        return accounts.usableNames();
    }

    public List<Row> shown(String actor) {
        PersonKey person = new PersonKey(actor);
        Set<String> hidden = marks.of(person).stream().filter(QuringAppMark::isHidden).map(QuringAppMark::getAppId)
                .collect(Collectors.toSet());
        return store.shownTo(person).stream().map(s -> row(s.app(), s.writable(), s.byRole() ? true : null,
                s.sharedTo(person) && hidden.contains(s.app().id()) ? true : null)).toList();
    }

    // ===== 조직 앱 — 게시 권한 =====

    AppStore.View create(String actor, JsonNode raw) {
        requirePublish(actor);
        try {
            AppInput body = uploads.input(raw);
            if (body.id() == null) {
                throw new AppRejectedException("id is required");
            }
            PickedApps market = picked.getIfAvailable();
            if (market != null && market.claims(body.id())) {
                throw new Refused(409, "app.conflict", "a market app or someone's pick holds '" + body.id()
                        + "' as its address");
            }
            AppUploads.Prepared prepared = uploads.prepare(body.id(), body);
            store.putBundle(prepared.bundle());
            AppStore.View created = store.create(prepared.manifest(), prepared.bundle().hash());
            changed(actor, created.id(), "create");
            return created;
        } catch (AppRejectedException e) {
            throw invalid(e.getMessage());
        } catch (AppStore.ConflictException e) {
            throw new Refused(409, "app.conflict", e.getMessage());
        }
    }

    public Row publish(String actor, JsonNode raw) {
        return row(create(actor, raw), null);
    }

    AppStore.View replace(String actor, String id, JsonNode raw) {
        requireChangeable(actor, id);
        try {
            AppInput body = uploads.input(raw);
            if (body.id() != null && !body.id().equals(id)) {
                throw new AppRejectedException("id in the body must equal the id in the path");
            }
            AppStore.View existing = store.liveApp(id).orElseThrow(AppAdmin::notFound);
            AppUploads.Prepared prepared = uploads.prepare(id, body, dataEndpointsOf(existing.bundleHash()));
            if (existing.ownerUserId() != null && prepared.manifest().needs() != null) {
                throw new AppRejectedException("a person's app has no needs — who reads it is its sharing");
            }
            store.putBundle(prepared.bundle());
            boolean owned = existing.ownerUserId() != null;
            if (owned) {
                versions.beforeOverwrite(existing);
            }
            AppStore.View view = store.update(prepared.manifest(), prepared.bundle().hash())
                    .orElseThrow(AppAdmin::notFound);
            if (owned) {
                versions.afterWrite(view.id(), view.bundleHash(), view.name(), actor.equals(view.ownerUserId()));
            }
            changed(actor, view.id(), "update");
            return view;
        } catch (AppRejectedException e) {
            throw invalid(e.getMessage());
        }
    }

    // manifest 의 꼴이 틀린 앱도 새 본문으로 고칠 수 있어야 한다. 저장소를 읽지 못한 것은 던져, 선언이 말없이 지워지지 않게 한다.
    private List<String> dataEndpointsOf(String bundleHash) {
        try {
            return manifests.of(bundleHash).map(AppManifest::dataEndpoints).orElse(List.of());
        } catch (AppRejectedException e) {
            return List.of();
        }
    }

    public Row replaceOrganizationApp(String actor, String id, JsonNode raw) {
        AppStore.View view = replace(actor, id, raw);
        return row(view, view.ownerUserId() == null ? null : true);
    }

    /** 조직 앱이면 게시 권한이, 사람이 가진 앱이면 주인·운영자가 지운다. 읽을 수 없는 앱은 없는 앱처럼 답한다. */
    public void delete(String actor, String id) {
        requireChangeable(actor, id);
        if (!store.delete(id)) {
            throw notFound();
        }
        changed(actor, id, "delete");
    }

    /** 앱의 manifest 가 말하는 보이스 — 읽을 수 없는 앱은 없는 앱처럼 답하고, 말하지 않으면 null 이다. */
    public AppVoice voiceOf(String actor, String id) {
        Row row = shown(actor).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow(AppAdmin::notFound);
        return manifests.of(row.bundleHash()).map(AppManifest::voice).orElse(null);
    }

    /**
     * manifest 가 말하는 앱의 아이콘과 보이스를 바꾼다 — 조직 앱이면 게시 권한이, 사람이 가진 앱이면 주인·운영자가. 사람이 가진 앱이면
     * Report Version 이 하나 남는다.
     *
     * @param changes {@code icon}·{@code voiceName}·{@code voiceTone} 가운데 바꿀 것만. 보이스의 것은 null 이면 말하지 않는 것으로 돌아간다
     */
    public Row changeManifest(String actor, String id, Map<String, String> changes) {
        requireChangeable(actor, id);
        try {
            for (int attempt = 0; attempt < RETRIES; attempt++) {
                AppStore.View now = store.liveApp(id).orElseThrow(AppAdmin::notFound);
                boolean owned = now.ownerUserId() != null;
                if (!owned && AppStore.VIA_DIRECTORY.equals(now.installPath())) {
                    throw invalid("'" + id + "' came with the deployment — its icon and voice are the ones in its own manifest");
                }
                AppManifest manifest = manifests.of(now.bundleHash()).orElseThrow(AppAdmin::notFound);
                AppManifest wanted = rewritten(manifest, changes);
                if (wanted.equals(manifest) && Objects.equals(wanted.icon(), now.icon())) {
                    return row(now, owned ? true : null);
                }
                Map<String, String> files = store.bundleFiles(now.bundleHash()).orElseThrow(AppAdmin::notFound);
                AppUploads.Prepared prepared = uploads.withManifest(files, wanted);
                store.putBundle(prepared.bundle());
                if (owned) {
                    versions.beforeOverwrite(now);
                }
                if (!store.replaceIcon(id, now.bundleHash(), wanted.icon(), prepared.bundle().hash())) {
                    continue;
                }
                if (owned) {
                    versions.afterWrite(id, prepared.bundle().hash(), now.name(), actor.equals(now.ownerUserId()));
                }
                changed(actor, id, changes.containsKey("icon") ? "icon:" + wanted.icon() : "voice");
                return row(store.liveApp(id).orElseThrow(AppAdmin::notFound), owned ? true : null);
            }
            throw new Refused(409, "app.conflict", "'" + id + "' kept being saved while it was changed");
        } catch (AppRejectedException e) {
            throw invalid(e.getMessage());
        }
    }

    private static AppManifest rewritten(AppManifest now, Map<String, String> changes) {
        AppManifest out = changes.containsKey("icon") ? now.withIcon(AppIcons.require(changes.get("icon"))) : now;
        AppVoice voice = now.voice();
        return out.withVoice(new AppVoice(
                changes.containsKey("voiceName") ? changes.get("voiceName") : voice == null ? null : voice.name(),
                changes.containsKey("voiceTone") ? changes.get("voiceTone") : voice == null ? null : voice.tone()));
    }

    // ===== 사람이 가진 앱 =====

    AppSharing.Sharing share(String actor, String id, String visibility, List<String> userIds, List<String> groupIds) {
        try {
            AppSharing.Shared shared = sharing.share(actor, id, visibility, userIds, groupIds);
            changed(actor, id, shared.code());
            return shared.now();
        } catch (AppSharing.Rejected e) {
            throw refused(e);
        }
    }

    public Row shareTo(String actor, String id, String visibility, List<String> userIds, List<String> groupIds) {
        return row(share(actor, id, visibility, userIds, groupIds).app(), true);
    }

    AppStore.View copy(String actor, String id) {
        try {
            AppStore.View made = sharing.copy(actor, id);
            changed(actor, made.id(), "copy");
            return made;
        } catch (AppSharing.Rejected e) {
            throw refused(e);
        } catch (AppRejectedException e) {
            throw invalid(e.getMessage());
        }
    }

    /** 복사할 앱의 이름 — 복사할 수 없는 앱이면 비어 있다. */
    public Optional<String> copyableName(String actor, String id) {
        return accounts.usable(actor).flatMap(caller -> sharing.copyable(caller, id)).map(AppSharing.Source::name);
    }

    public Row copyOf(String actor, String id) {
        return row(copy(actor, id), true);
    }

    // ===== 앱 칸 — 그 사람의 핀·별·숨김·폴더 =====

    private static final int MAX_ORDERED = 2000;

    /** @return 핀을 단 앱의 마지막으로 연 때(UTC) — 연 적이 없으면 null */
    LocalDateTime pin(String actor, String appId) {
        requireApp(appId);
        return marks.pin(new PersonKey(actor), appId);
    }

    public void pinApp(String actor, String appId) {
        pin(actor, appId);
    }

    public void unpin(String actor, String appId) {
        requireApp(appId);
        marks.unpin(new PersonKey(actor), appId);
    }

    /** @return 바뀐 뒤 핀 전부의 순서 */
    public List<String> orderPins(String actor, List<String> appIds) {
        if (appIds == null || appIds.size() > MAX_ORDERED) {
            throw invalid("appIds must be a list of at most " + MAX_ORDERED + " app ids");
        }
        appIds.forEach(AppAdmin::requireApp);
        if (new HashSet<>(appIds).size() != appIds.size()) {
            throw invalid("appIds names an app twice");
        }
        return marks.orderPins(new PersonKey(actor), appIds);
    }

    /** 공유받은 앱을 이 사람의 목록에서만 숨긴다 — 공유 범위와 다른 사람의 목록은 그대로다. */
    public void hide(String actor, String appId) {
        requireApp(appId);
        PersonKey person = new PersonKey(actor);
        if (store.shownTo(person).stream().noneMatch(s -> s.app().id().equals(appId) && s.sharedTo(person))) {
            throw invalid("only an app someone shared with you can be hidden from your list");
        }
        marks.hide(person, appId);
    }

    public void unhide(String actor, String appId) {
        requireApp(appId);
        marks.unhide(new PersonKey(actor), appId);
    }

    public List<AppFolder> replaceFolders(String actor, List<AppFolder> folders) {
        AppFolderRules.Checked checked = AppFolderRules.check(folders);
        if (checked.reason() != null) {
            throw invalid(checked.reason());
        }
        marks.replaceFolders(new PersonKey(actor), checked.folders());
        return checked.folders();
    }

    public void star(String actor, String appId) {
        requireApp(appId);
        stars.star(new PersonKey(actor), appId);
    }

    public void unstar(String actor) {
        stars.unstar(new PersonKey(actor));
    }

    // ===== 도우미 =====

    private static void requireApp(String appId) {
        if (appId == null || !AppManifest.ID.matcher(appId).matches()) {
            throw invalid("a valid appId is required");
        }
    }

    private void requirePublish(String actor) {
        if (!permissions.admit(actor, AppPermissions.APP_PUBLISH)) {
            throw new Refused(403, "auth.forbidden", "publishing an app needs its permission");
        }
    }

    // 주인 없는 앱은 게시 권한이, 사람이 가진 앱은 주인·운영자가 정한다. 읽을 수 없는 앱은 없는 앱처럼 답한다.
    private void requireChangeable(String actor, String id) {
        switch (sharing.gate(actor, id)) {
            case ORGANIZATION -> requirePublish(actor);
            case OWNED_WRITABLE -> { }
            case OWNED_READ_ONLY -> throw new Refused(403, "app.readOnly", "a shared app is changed in a copy of one's own");
            case OWNED_HIDDEN -> throw notFound();
        }
    }

    private void changed(String actor, String appId, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.APP_CHANGED, "app:" + appId,
                null, kind, null, null));
    }

    private static Row row(AppStore.View view, Boolean writable) {
        return row(view, writable, null, null);
    }

    private static Row row(AppStore.View view, Boolean writable, Boolean byRole, Boolean hidden) {
        return new Row(view.id(), view.name(), view.visibility() == null ? null : view.visibility().name(),
                view.ownerUserId(), writable, view.bundleHash(), view.icon(), byRole, hidden);
    }

    private static Refused refused(AppSharing.Rejected e) {
        return switch (e.kind()) {
            case NOT_FOUND -> notFound();
            case FORBIDDEN -> new Refused(403, "app.shareForbidden", e.getMessage());
            case INVALID -> invalid(e.getMessage());
        };
    }

    private static Refused notFound() {
        return new Refused(404, "app.notFound", "no such app or bundle");
    }

    private static Refused invalid(String message) {
        return new Refused(400, "app.invalidValue", message);
    }
}
