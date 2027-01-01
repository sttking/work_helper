package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 앱 저장소 — 앱 줄과 번들. 여러 인스턴스가 같은 DB 를 보므로 모든 쓰기는 기본 키나 조건부 UPDATE 한 문장이 승자를 정한다.
 *
 * <p>불변식: 번들은 해시로 불변이다(쓴 뒤 고치지 않는다). 앱 줄이 가리키는 해시의 번들은 항상 있다 — 번들을 먼저 쓰고 줄을 쓴다.
 * 번들은 지우지 않는다 — 앱의 Report Version({@link AppReportVersions})이 지금 앱 줄이 가리키지 않는 번들도 가리킨다.
 */
@Service
class AppStore {

    static final String OWNED_BY_DEPLOYMENT = "deployment";
    static final String OWNED_BY_PERSON = "person";
    static final String VIA_DIRECTORY = "directory";
    static final String VIA_API = "api";

    private static final String TEXT_TYPE = "app_bundle";
    private static final String TEXT_FIELD = "files";
    private static final int RETRIES = 3;
    private static final TypeReference<TreeMap<String, String>> FILES = new TypeReference<>() { };

    /** 목록·응답이 쓰는 앱 한 줄. */
    record View(String id, String name, String icon, String rail, String needs, String bundleHash,
                String installPath, String ownerUserId, AppVisibility visibility,
                LocalDateTime updatedAt) {
    }

    /**
     * 앱 칸의 앱 한 줄 — {@code writable} 은 이 사람이 이 앱을 고치고 지울 수 있다는 뜻이고, {@code byRole} 은 주인도 아니고 공유받지도
     * 않았는데 운영자라서만 읽는다는 뜻이다.
     */
    record Shown(View app, boolean writable, boolean byRole) {

        /** 다른 사람이 이 사람에게 공유한 앱인가. */
        boolean sharedTo(PersonKey person) {
            return app.ownerUserId() != null && !app.ownerUserId().equals(person.userId()) && !byRole;
        }
    }

    enum Outcome { CREATED, UPDATED, UNCHANGED, SKIPPED_API_OWNED, SKIPPED_DELETED }

    /** 만들기에서 같은 id 의 살아 있는 앱이 이미 있다. */
    static class ConflictException extends RuntimeException {
        ConflictException(String id) {
            super("app '" + id + "' already exists");
        }
    }

    private final QuringAppRepository apps;
    private final QuringAppBundleRepository bundles;
    private final LongTexts texts;
    private final ObjectMapper json;
    private final Accounts accounts;
    private final AppShareTargets shareTargets;
    private final AppShareGroups shareGroups;
    private final Memberships memberships;
    private final AppReportVersions versions;
    private final TransactionTemplate tx;

    AppStore(QuringAppRepository apps, QuringAppBundleRepository bundles, LongTexts texts,
             ObjectMapper json, Accounts accounts, AppShareTargets shareTargets, AppShareGroups shareGroups,
             Memberships memberships, AppReportVersions versions, PlatformTransactionManager transactionManager) {
        this.apps = apps;
        this.bundles = bundles;
        this.texts = texts;
        this.json = json;
        this.accounts = accounts;
        this.shareTargets = shareTargets;
        this.shareGroups = shareGroups;
        this.memberships = memberships;
        this.versions = versions;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 번들이 이미 있으면 아무것도 하지 않는다. @return 이번 호출이 쓴 것이면 true */
    boolean putBundle(Bundle bundle) {
        if (hasBundle(bundle.hash())) {
            return false;
        }
        try {
            tx.executeWithoutResult(status -> insertBundle(bundle));
            return true;
        } catch (DataIntegrityViolationException e) {
            // 같은 해시는 같은 내용이다 — 다른 인스턴스가 먼저 썼으면 그것으로 됐다.
            if (hasBundle(bundle.hash())) {
                return false;
            }
            throw e;
        }
    }

    boolean hasBundle(String hash) {
        return Boolean.TRUE.equals(tx.execute(status -> bundles.existsById(hash)));
    }

    Optional<Map<String, String>> bundleFiles(String hash) {
        return tx.execute(status -> {
            if (!bundles.existsById(hash)) {
                return Optional.empty();
            }
            String text = texts.read(TEXT_TYPE, hash, TEXT_FIELD);
            if (text == null) {
                throw new IllegalStateException("bundle " + hash + " has its marker but no files");
            }
            try {
                return Optional.of(json.readValue(text, FILES));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("bundle " + hash + " files are not readable", e);
            }
        });
    }

    List<View> liveApps() {
        return tx.execute(status -> apps.findByDeletedAtIsNullOrderByAppId().stream().map(AppStore::view).toList());
    }

    /**
     * 이 사람의 앱 칸에 올라오는 앱 — 앱 목록과 시작 질문이 같은 판정을 쓴다. 주인 없는 앱은 {@link AppNeeds}, 사람이 가진 앱은
     * {@link AppAccess}(주인·공유 범위)다. 역할과 Group 구성원은 부를 때마다 다시 읽으므로 거둔 역할이나 뺀 구성원은 다음 목록에서
     * 빠진다; 쓸 수 없는 계정은 조건 없는 앱만 본다.
     */
    List<View> visibleTo(PersonKey person) {
        return shownTo(person).stream().map(Shown::app).toList();
    }

    /** 이 사람의 앱 칸에 올라오는 앱과, 그 사람이 그 앱을 고칠 수 있는지 — 고칠 수 있는 것은 사람이 가진 앱의 주인과 운영자뿐이다. */
    List<Shown> shownTo(PersonKey person) {
        List<View> live = liveApps();
        Optional<Account> account = null;
        Map<String, List<String>> designated = null;
        Map<String, List<Long>> picked = null;
        List<Long> memberOf = null;
        List<Shown> out = new ArrayList<>();
        for (View app : live) {
            if (app.ownerUserId() == null) {
                AppNeeds needs = AppNeeds.parse(json, app.needs());
                Set<Role> held = null;
                if (!needs.everyone()) {
                    if (account == null) {
                        account = accounts.usable(person.userId());
                    }
                    held = account.map(Account::roles).orElse(Set.of());
                }
                if (needs.admits(held)) {
                    out.add(new Shown(app, false, false));
                }
                continue;
            }
            if (account == null) {
                account = accounts.usable(person.userId());
            }
            if (account.isEmpty()) {
                continue;
            }
            if (designated == null) {
                designated = shareTargets.readAll(live.stream()
                        .filter(a -> a.visibility() == AppVisibility.USERS).map(View::id).toList());
                picked = shareGroups.readAll(live.stream()
                        .filter(a -> a.visibility() == AppVisibility.GROUPS).map(View::id).toList());
            }
            if (memberOf == null && app.visibility() == AppVisibility.GROUPS) {
                memberOf = memberships.groupsOf(person.userId());
            }
            AppAccess.Audience audience = new AppAccess.Audience(designated.getOrDefault(app.id(), List.of()),
                    picked.getOrDefault(app.id(), List.of()), memberOf == null ? List.of() : memberOf);
            if (AppAccess.readable(app, account.get(), audience)) {
                boolean byRole = !app.ownerUserId().equals(person.userId())
                        && !AppAccess.sharedWith(app, account.get(), audience);
                out.add(new Shown(app, AppAccess.writable(app, account.get()), byRole));
            }
        }
        return out;
    }

    /** 한 앱을 이 계정이 읽을 수 있나 — {@link #visibleTo} 와 같은 판정이다. */
    boolean readableBy(View app, Account account) {
        if (app.ownerUserId() == null) {
            AppNeeds needs = AppNeeds.parse(json, app.needs());
            return needs.admits(account.roles());
        }
        return AppAccess.readable(app, account, new AppAccess.Audience(
                app.visibility() == AppVisibility.USERS ? shareTargets.read(app.id()) : List.of(),
                app.visibility() == AppVisibility.GROUPS ? shareGroups.read(app.id()) : List.of(),
                app.visibility() == AppVisibility.GROUPS ? memberships.groupsOf(account.userId()) : List.of()));
    }

    Optional<View> liveApp(String id) {
        return tx.execute(status -> apps.findById(id).filter(a -> a.getDeletedAt() == null).map(AppStore::view));
    }

    boolean isDeleted(String id) {
        return Boolean.TRUE.equals(tx.execute(status -> apps.findById(id).filter(a -> a.getDeletedAt() != null).isPresent()));
    }

    /** 디렉터리 가져오기의 한 걸음 — 번들은 이미 {@link #putBundle} 로 들어 있어야 한다. */
    Outcome importFromDirectory(AppManifest manifest, String hash) {
        for (int attempt = 0; attempt < RETRIES; attempt++) {
            Optional<QuringApp> row = tx.execute(status -> apps.findById(manifest.id()));
            if (row.isEmpty()) {
                try {
                    tx.executeWithoutResult(status -> apps.saveAndFlush(newRow(manifest, hash, VIA_DIRECTORY)));
                    return Outcome.CREATED;
                } catch (DataIntegrityViolationException e) {
                    continue; // 다른 인스턴스가 먼저 만들었다 — 다시 읽어 판단한다
                }
            }
            QuringApp existing = row.get();
            if (existing.getDeletedAt() != null) {
                return Outcome.SKIPPED_DELETED;
            }
            if (!VIA_DIRECTORY.equals(existing.getInstallPath())) {
                return Outcome.SKIPPED_API_OWNED;
            }
            if (existing.getBundleHash().equals(hash)) {
                return Outcome.UNCHANGED;
            }
            int changed = tx.execute(status -> apps.replaceDirectoryBundle(manifest.id(), existing.getBundleHash(),
                    manifest.name(), manifest.icon(), manifest.rail(), manifest.needs(), hash, now()));
            if (changed == 1) {
                return Outcome.UPDATED;
            }
        }
        throw new IllegalStateException("app '" + manifest.id() + "' kept changing while it was imported");
    }

    /** @throws ConflictException 같은 id 의 살아 있는 앱이 있을 때 */
    View create(AppManifest manifest, String hash) {
        for (int attempt = 0; attempt < RETRIES; attempt++) {
            Optional<QuringApp> row = tx.execute(status -> apps.findById(manifest.id()));
            if (row.isEmpty()) {
                try {
                    tx.executeWithoutResult(status -> apps.saveAndFlush(newRow(manifest, hash, VIA_API)));
                    return liveApp(manifest.id()).orElseThrow();
                } catch (DataIntegrityViolationException e) {
                    continue;
                }
            }
            if (row.get().getDeletedAt() == null) {
                throw new ConflictException(manifest.id());
            }
            int revived = tx.execute(status -> apps.reviveDeleted(manifest.id(), manifest.name(), manifest.icon(),
                    manifest.rail(), manifest.needs(), hash, now()));
            if (revived == 1) {
                return liveApp(manifest.id()).orElseThrow();
            }
        }
        throw new ConflictException(manifest.id());
    }

    Optional<View> update(AppManifest manifest, String hash) {
        int changed = tx.execute(status -> apps.updateLive(manifest.id(), manifest.name(), manifest.icon(),
                manifest.rail(), manifest.needs(), hash, now()));
        return changed == 1 ? liveApp(manifest.id()) : Optional.empty();
    }

    /** @return 앱이 {@code previousHash} 를 더는 가리키지 않으면(그 사이 저장·삭제) false */
    boolean replaceIcon(String id, String previousHash, String icon, String hash) {
        return tx.execute(status -> apps.replaceIcon(id, previousHash, icon, hash, now())) == 1;
    }

    /** 사람이 가진 새 앱 — PERSONAL 로 난다. 번들은 이미 {@link #putBundle} 로 들어 있어야 한다. */
    View createOwned(AppManifest manifest, String hash, String ownerUserId) {
        try {
            tx.executeWithoutResult(status -> apps.saveAndFlush(newOwnedRow(manifest, hash, ownerUserId)));
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException(manifest.id());
        }
        return liveApp(manifest.id()).orElseThrow();
    }

    boolean delete(String id) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (apps.lockLive(id).isEmpty()) {
                return false;
            }
            shareTargets.clear(id);
            shareGroups.clear(id);
            versions.purge(id);
            return apps.markDeleted(id, now()) == 1;
        }));
    }

    private void insertBundle(Bundle bundle) {
        if (bundles.existsById(bundle.hash())) {
            return;
        }
        // 표지를 먼저 — 같은 해시를 동시에 쓰는 쪽은 여기서 기본 키로 갈린다.
        bundles.saveAndFlush(QuringAppBundle.builder().bundleHash(bundle.hash()).fileCount(bundle.files().size())
                .totalBytes(bundle.totalBytes()).createdAt(now()).build());
        try {
            texts.write(TEXT_TYPE, bundle.hash(), TEXT_FIELD,
                    json.writeValueAsString(new TreeMap<>(bundle.files())));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static QuringApp newRow(AppManifest manifest, String hash, String installPath) {
        LocalDateTime now = now();
        return QuringApp.builder().appId(manifest.id()).name(manifest.name()).icon(manifest.icon())
                .rail(manifest.rail()).ownedBy(OWNED_BY_DEPLOYMENT).installPath(installPath).needs(manifest.needs())
                .bundleHash(hash).createdAt(now).updatedAt(now).build();
    }

    private static QuringApp newOwnedRow(AppManifest manifest, String hash, String ownerUserId) {
        LocalDateTime now = now();
        return QuringApp.builder().appId(manifest.id()).name(manifest.name()).icon(manifest.icon())
                .rail(manifest.rail()).ownedBy(OWNED_BY_PERSON).installPath(VIA_API).bundleHash(hash)
                .ownerUserId(ownerUserId).visibility(AppVisibility.PERSONAL.name())
                .createdAt(now).updatedAt(now).build();
    }

    private static View view(QuringApp app) {
        return new View(app.getAppId(), app.getName(), app.getIcon(), app.getRail(), app.getNeeds(),
                app.getBundleHash(), app.getInstallPath(), app.getOwnerUserId(),
                AppVisibility.parse(app.getVisibility()).orElse(null), app.getUpdatedAt());
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC());
    }
}
