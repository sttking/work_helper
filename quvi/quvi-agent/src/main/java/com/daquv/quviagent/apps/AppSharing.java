package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.GroupDeletions;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.group.QuringGroup;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 사람이 가진 앱의 공유 — 읽기만 넓히고, 고치려면 복사한다. 앱 줄을 잠근 트랜잭션 하나가 읽고 판정하고 쓰므로 같은 앱의 공유·삭제가
 * 줄을 선다.
 *
 * <p>불변식: 받는 사람 목록은 범위가 USERS 일 때만, Group 목록은 GROUPS 일 때만 있다. 계정이나 Group 이 지워지면 그 id 는 모든 목록에서
 * 빠지고, 비는 앱은 PERSONAL 로 돌아간다. 공유가 바꾸는 것은 앱이 읽히는 폭뿐이다 — 앱이 부르는 것은 여는 사람의 권한으로 부르므로(QAP-I2) 받는 사람이 앱을 거쳐 더 보는 것은
 * 없다.
 */
@Service
class AppSharing implements AccountDeletions, GroupDeletions {

    enum Kind { NOT_FOUND, FORBIDDEN, INVALID }

    /** 요청이 거절됐다 — {@code message} 는 사람에게 그대로 나간다. */
    static class Rejected extends RuntimeException {
        private final Kind kind;

        Rejected(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        Kind kind() {
            return kind;
        }
    }

    /** 공유 칸의 지금 모양 — {@code userIds} 는 USERS 일 때만, {@code groupIds} 는 GROUPS 일 때만 차 있다. */
    record Sharing(AppStore.View app, List<String> userIds, List<Long> groupIds) {

        // 범위와 받는 쪽의 수 — 누구인지는 싣지 않는다.
        private String range() {
            int to = userIds.size() + groupIds.size();
            return app.visibility().name() + (to == 0 ? "" : "." + to);
        }
    }

    /** 바뀐 공유. {@link #code} 는 Audit Log 의 줄이 드는 앞뒤 범위다. */
    record Shared(Sharing before, Sharing now) {

        String code() {
            return "share:" + before.range() + ":" + now.range();
        }
    }

    private static final int ID_ATTEMPTS = 3;
    private static final String ALL_OPERATOR_ONLY = "only an operator shares an app with everyone — share it to chosen "
            + "accounts (USERS) or to Groups you belong to (GROUPS)";

    private final QuringAppRepository apps;
    private final AppShareTargets targets;
    private final AppShareGroups groups;
    private final Groups groupDirectory;
    private final Memberships memberships;
    private final AppStore store;
    private final AppManifests manifests;
    private final AppUploads uploads;
    private final Accounts accounts;
    private final AppPicks picks;
    private final TransactionTemplate tx;

    AppSharing(QuringAppRepository apps, AppShareTargets targets, AppShareGroups groups, Groups groupDirectory,
               Memberships memberships, AppStore store, AppManifests manifests, AppUploads uploads, Accounts accounts,
               AppPicks picks, PlatformTransactionManager transactionManager) {
        this.apps = apps;
        this.targets = targets;
        this.groups = groups;
        this.groupDirectory = groupDirectory;
        this.memberships = memberships;
        this.store = store;
        this.manifests = manifests;
        this.uploads = uploads;
        this.accounts = accounts;
        this.picks = picks;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * 공유 범위를 바꾼다. 받는 사람과 Group 목록이 그 범위의 대상 전부다(더하기가 아니라 바꾸기).
     *
     * @param userIds  USERS 일 때의 받는 사람 — 공백·중복·주인 자신은 빠진다. 그 밖의 범위에서는 보지 않는다
     * @param groupIds GROUPS 일 때의 Group(id 의 십진 글) — 중복은 빠진다. 그 밖의 범위에서는 보지 않는다
     * @throws Rejected 읽을 수 없는 앱이거나, 이 사람이 이 폭으로 열 수 없거나, 받는 사람이나 Group 을 쓸 수 없을 때
     */
    Shared share(String userId, String appId, String visibility, List<String> userIds, List<String> groupIds) {
        AppVisibility wanted = AppVisibility.parse(visibility)
                .orElseThrow(() -> new Rejected(Kind.INVALID, "visibility is PERSONAL, USERS, GROUPS or ALL"));
        return tx.execute(status -> {
            Account caller = accounts.usable(userId)
                    .orElseThrow(() -> new Rejected(Kind.FORBIDDEN, "this account cannot share now"));
            QuringApp row = apps.lockLive(appId).filter(a -> a.getOwnerUserId() != null)
                    .orElseThrow(AppSharing::notFound);
            AppStore.View app = store.liveApp(appId).orElseThrow(AppSharing::notFound);
            // 읽을 수 없는 앱은 없는 것이다 — 권한 거절보다 먼저여야 거절이 앱이 있다는 것을 알리지 않는다.
            if (!store.readableBy(app, caller)) {
                throw notFound();
            }
            Sharing before = current(appId);
            List<String> designated = (userIds == null ? List.<String>of() : userIds).stream()
                    .filter(Objects::nonNull).map(String::trim)
                    .filter(id -> !id.isEmpty() && !id.equals(row.getOwnerUserId())).distinct().toList();
            List<Long> picked = groupIds(groupIds);
            boolean owner = row.getOwnerUserId().equals(caller.userId());
            boolean empty = wanted == AppVisibility.USERS && designated.isEmpty()
                    || wanted == AppVisibility.GROUPS && picked.isEmpty();
            if (wanted == AppVisibility.PERSONAL || empty) {
                if (!owner && !AppAccess.operator(caller)) {
                    throw new Rejected(Kind.FORBIDDEN, "only the owner or an operator narrows an app's sharing");
                }
                narrow(appId);
            } else if (wanted == AppVisibility.USERS) {
                if (!owner) {
                    throw new Rejected(Kind.FORBIDDEN, "only the owner shares an app to chosen accounts");
                }
                requireShareable(caller, wanted, designated, picked);
                groups.clear(appId);
                targets.write(appId, designated);
                apps.setVisibility(appId, AppVisibility.USERS.name(), now());
            } else if (wanted == AppVisibility.GROUPS) {
                if (!owner) {
                    throw new Rejected(Kind.FORBIDDEN, "only the owner shares an app to Groups");
                }
                requireShareable(caller, wanted, designated, picked);
                targets.clear(appId);
                groups.write(appId, picked);
                apps.setVisibility(appId, AppVisibility.GROUPS.name(), now());
            } else {
                requireShareable(caller, wanted, designated, picked);
                if (!AppAccess.writable(app, caller)) {
                    throw new Rejected(Kind.FORBIDDEN, ALL_OPERATOR_ONLY);
                }
                // 범위 전체가 지정한 대상을 덮는다 — 남겨 두면 내렸을 때 옛 목록이 되살아난다.
                targets.clear(appId);
                groups.clear(appId);
                apps.setVisibility(appId, AppVisibility.ALL.name(), now());
            }
            return new Shared(before, current(appId));
        });
    }

    /**
     * 이 사람이 이 범위를 이 대상으로 열 수 있나 — 앱을 쓰기 전에 저장이 먼저 묻는 판정이기도 하다. 소유는 묻지 않는다.
     *
     * @throws Rejected 쓸 수 없는 범위이거나, 쓸 수 없는 계정이나 없는 Group 을 골랐거나, 구성원이 아닌 Group 을 골랐을 때
     */
    void requireShareable(Account caller, AppVisibility wanted, List<String> userIds, List<Long> groupIds) {
        switch (wanted) {
            case ALL -> {
                if (!AppAccess.operator(caller)) {
                    throw new Rejected(Kind.FORBIDDEN, ALL_OPERATOR_ONLY);
                }
            }
            case USERS -> {
                List<String> unusable = userIds.stream().filter(id -> accounts.usable(id).isEmpty()).toList();
                if (!unusable.isEmpty()) {
                    throw new Rejected(Kind.INVALID, "not accounts that can be used: " + String.join(", ", unusable));
                }
            }
            case GROUPS -> {
                List<Long> missing = groupIds.stream().filter(id -> groupDirectory.live(id).isEmpty()).toList();
                if (!missing.isEmpty()) {
                    throw new Rejected(Kind.INVALID, "no such Group: " + join(missing));
                }
                if (!AppAccess.operator(caller)) {
                    List<Long> mine = memberships.groupsOf(caller.userId());
                    List<Long> foreign = groupIds.stream().filter(id -> !mine.contains(id)).toList();
                    if (!foreign.isEmpty()) {
                        throw new Rejected(Kind.FORBIDDEN, "an app is shared only to Groups its owner belongs to — not: "
                                + join(foreign));
                    }
                }
            }
            case PERSONAL -> { }
        }
    }

    /** 한 앱을 고치거나 지우려는 사람이 어느 길로 가는가. */
    enum Gate {
        /** 주인 없는 앱 — 게시 권한이 정한다. */
        ORGANIZATION,
        /** 사람이 가진 앱이고 이 사람이 주인이거나 운영자다. */
        OWNED_WRITABLE,
        /** 읽을 수는 있으나 고칠 수 없다 — 복사해서 고친다. */
        OWNED_READ_ONLY,
        /** 이 사람에게는 없는 앱이다. */
        OWNED_HIDDEN
    }

    Gate gate(String userId, String appId) {
        return tx.execute(status -> {
            Optional<AppStore.View> app = store.liveApp(appId).filter(a -> a.ownerUserId() != null);
            if (app.isEmpty()) {
                return Gate.ORGANIZATION;
            }
            Optional<Account> caller = accounts.usable(userId);
            if (caller.isEmpty() || !store.readableBy(app.get(), caller.get())) {
                return Gate.OWNED_HIDDEN;
            }
            return AppAccess.writable(app.get(), caller.get()) ? Gate.OWNED_WRITABLE : Gate.OWNED_READ_ONLY;
        });
    }

    /** 받는 사람과 Group 목록 — 고칠 수 있는 사람에게만. 받는 사람끼리는 서로를 모른다. */
    Optional<Sharing> sharingOf(String userId, String appId) {
        return tx.execute(status -> {
            Optional<Account> caller = accounts.usable(userId);
            Optional<AppStore.View> app = store.liveApp(appId).filter(a -> a.ownerUserId() != null);
            if (caller.isEmpty() || app.isEmpty() || !AppAccess.writable(app.get(), caller.get())) {
                return Optional.empty();
            }
            return Optional.of(current(appId));
        });
    }

    /** 복사할 앱 — 그 사람에게 보이는 이름과 지금 실리는 번들. */
    record Source(String name, String bundleHash) {
    }

    /** 이 사람이 이 주소로 복사할 수 있는 앱 — 읽을 수 있는 앱이거나, 그 사람의 목록에 이 별칭으로 선 마켓에서 고른 앱. 없으면 비어 있다. */
    Optional<Source> copyable(Account caller, String appId) {
        Optional<Source> readable = store.liveApp(appId).filter(app -> store.readableBy(app, caller))
                .map(app -> new Source(app.name(), app.bundleHash()));
        if (readable.isPresent()) {
            return readable;
        }
        // 목록과 같은 판정이다 — 조직 앱에 가린 고른 앱은 여기서도 없다.
        List<String> shown = store.shownTo(new PersonKey(caller.userId())).stream().map(s -> s.app().id()).toList();
        return picks.shownTo(caller.userId(), shown).stream()
                .filter(p -> p.pick().alias().equalsIgnoreCase(appId)).findFirst()
                .map(p -> new Source(p.manifest().name(), p.pick().bundleHash()));
    }

    /**
     * 읽을 수 있는 앱의 사본 — 부른 사람이 주인이고 PERSONAL 이며 id 가 새로 난다. 원본의 공유 범위·받는 사람·{@code needs} 는 따라오지
     * 않는다. 주인 없는 앱(조직 앱)도 읽을 수 있으면 복사하고, 마켓에서 고른 앱은 그 사람에게 실리는 revision 을 복사한다.
     *
     * @throws Rejected 읽을 수 없는 앱일 때
     */
    AppStore.View copy(String userId, String appId) {
        Account caller = accounts.usable(userId)
                .orElseThrow(() -> new Rejected(Kind.FORBIDDEN, "this account cannot copy now"));
        Source source = copyable(caller, appId).orElseThrow(AppSharing::notFound);
        Map<String, String> files = store.bundleFiles(source.bundleHash()).orElseThrow(AppSharing::notFound);
        AppManifest manifest = manifests.of(source.bundleHash()).orElseThrow(AppSharing::notFound);
        for (int attempt = 0; attempt < ID_ATTEMPTS; attempt++) {
            AppUploads.Prepared prepared = uploads.copyOf(files, manifest, newId());
            store.putBundle(prepared.bundle());
            try {
                return store.createOwned(prepared.manifest(), prepared.bundle().hash(), caller.userId());
            } catch (AppStore.ConflictException e) {
                continue; // 같은 id 가 이미 있다 — 다른 id 로 다시
            }
        }
        throw new IllegalStateException("no free id for a copy of app '" + appId + "'");
    }

    @Override
    public void accountDeleted(String userId) {
        tx.executeWithoutResult(status -> {
            for (String appId : targets.appsSharedWith(userId)) {
                apps.lockLive(appId);
                targets.remove(appId, userId);
                if (targets.read(appId).isEmpty()) {
                    // 주인도 지워졌으면 좁혀 봐야 읽을 사람이 없다 — 치운다.
                    store.liveApp(appId).filter(a -> a.visibility() == AppVisibility.USERS)
                            .ifPresent(a -> {
                                if (accounts.isLive(a.ownerUserId())) {
                                    narrow(appId);
                                } else {
                                    store.delete(appId);
                                }
                            });
                }
            }
            // 지운 id 의 개인 앱은 같은 id 의 새 계정이 승계하지 못하게 치운다. 공유된 것은 받는 사람들이 쓰고 있어 둔다.
            for (AppStore.View app : store.liveApps()) {
                if (userId.equals(app.ownerUserId()) && app.visibility() == AppVisibility.PERSONAL) {
                    store.delete(app.id());
                }
            }
        });
    }

    @Override
    public void groupDeleted(Long groupId) {
        tx.executeWithoutResult(status -> {
            for (String appId : groups.appsSharedWith(groupId)) {
                apps.lockLive(appId);
                groups.remove(appId, groupId);
                if (groups.read(appId).isEmpty()) {
                    // 주인이 지워졌으면 좁혀 봐야 읽을 사람이 없다 — 치운다.
                    store.liveApp(appId).filter(a -> a.visibility() == AppVisibility.GROUPS).ifPresent(a -> {
                        if (accounts.isLive(a.ownerUserId())) {
                            narrow(appId);
                        } else {
                            store.delete(appId);
                        }
                    });
                }
            }
        });
    }

    private void narrow(String appId) {
        targets.clear(appId);
        groups.clear(appId);
        apps.setVisibility(appId, AppVisibility.PERSONAL.name(), now());
    }

    private Sharing current(String appId) {
        AppStore.View app = store.liveApp(appId).orElseThrow();
        return new Sharing(app, app.visibility() == AppVisibility.USERS ? targets.read(appId) : List.of(),
                app.visibility() == AppVisibility.GROUPS ? groups.read(appId) : List.of());
    }

    /** @throws Rejected id 가 아닌 글이 있을 때 */
    static List<Long> groupIds(List<String> texts) {
        List<Long> out = new ArrayList<>();
        for (String text : texts == null ? List.<String>of() : texts) {
            if (text == null || text.isBlank()) {
                continue;
            }
            try {
                Long id = Long.valueOf(text.strip());
                if (!out.contains(id)) {
                    out.add(id);
                }
            } catch (NumberFormatException e) {
                throw new Rejected(Kind.INVALID, "not a Group id: " + text.strip());
            }
        }
        return List.copyOf(out);
    }

    /** 살아 있는 Group 의 이름 — 입력의 차례대로, 없는 Group 은 빠진다. */
    List<String> groupNames(List<Long> ids) {
        return ids.stream().map(id -> groupDirectory.live(id).map(QuringGroup::getName)).flatMap(Optional::stream).toList();
    }

    /** 이 사람이 {@code GROUPS} 로 고를 수 있는 Group — 운영자는 모든 Group, 그 밖의 사람은 자기가 구성원인 Group. 이름 순. */
    Map<Long, String> pickableGroups(Account caller) {
        Map<Long, String> live = groupDirectory.liveNames();
        if (AppAccess.operator(caller)) {
            return live;
        }
        List<Long> mine = memberships.groupsOf(caller.userId());
        Map<Long, String> out = new LinkedHashMap<>();
        live.forEach((id, name) -> {
            if (mine.contains(id)) {
                out.put(id, name);
            }
        });
        return out;
    }

    private static String join(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static String newId() {
        return "app-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private static Rejected notFound() {
        return new Rejected(Kind.NOT_FOUND, "no such app");
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC());
    }
}
